package org.unibl.etf.invoice.approval.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.rabbitmq.client.AMQP;

import org.unibl.etf.invoice.approval.processing.ApprovalEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class RabbitMqApprovalEventPublisherTest {
    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class,
                () -> new RabbitMqApprovalEventPublisher(
                        "host",
                        5672,
                        "/",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.ROUTING_APPROVED,
                        RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                        5000,
                        null,
                        new FakeConnectionProvider()));
        assertThrows(NullPointerException.class,
                () -> new RabbitMqApprovalEventPublisher(
                        "host",
                        5672,
                        "/",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.ROUTING_APPROVED,
                        RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                        5000,
                        new InvoiceEventJsonCodec(),
                        null));
    }

    @Test
    void publishBeforeStartIsRejected() {
        RabbitMqApprovalEventPublisher publisher = publisher(new FakeConnectionProvider());

        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, approvedEvent()));
    }

    @Test
    void startAfterCloseIsRejectedAndRepeatedCloseIsSafe() {
        RabbitMqApprovalEventPublisher publisher = publisher(new FakeConnectionProvider());

        publisher.close();
        publisher.close();

        assertThrows(ApprovalEventPublishingException.class, publisher::start);
    }

    @Test
    void publishesPersistentMandatoryJsonWithTopologyConstants() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqApprovalEventPublisher publisher = publisher(provider);
        publisher.start();

        publisher.publish(RabbitMqTopology.ROUTING_APPROVED, approvedEvent());

        FakeChannel channel = provider.connection.channels.getFirst();
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE, channel.exchangeName);
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE_TYPE, channel.exchangeType);
        assertTrue(channel.exchangeDurable);
        assertEquals(RabbitMqTopology.ROUTING_APPROVED, channel.routingKey);
        assertTrue(channel.mandatory);
        assertEquals(2, channel.properties.getDeliveryMode());
        assertEquals("application/json", channel.properties.getContentType());
        assertEquals("UTF-8", channel.properties.getContentEncoding());
        assertEquals("message-approved", channel.properties.getMessageId());
        assertEquals(RabbitMqTopology.ROUTING_APPROVED, channel.properties.getType());
        assertEquals(0, channel.properties.getHeaders().get("retry-count"));
        assertTrue(channel.confirmSelected);
        assertTrue(channel.waitedForConfirm);
        assertTrue(channel.closed);
        assertFalse(channel.properties.getHeaders().containsValue("client@example.com"));
    }

    @Test
    void unsupportedRoutingKeyIsRejected() throws Exception {
        RabbitMqApprovalEventPublisher publisher = startedPublisher();

        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, approvedEvent()));
    }

    @Test
    void mismatchedStatusRoutingIsRejected() throws Exception {
        RabbitMqApprovalEventPublisher publisher = startedPublisher();

        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, pendingEvent()));
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_PENDING_APPROVAL, approvedEvent()));
    }

    @Test
    void malformedApprovedOrPendingEventsAreRejected() throws Exception {
        RabbitMqApprovalEventPublisher publisher = startedPublisher();
        InvoiceEvent missingMessageId = approvedEvent();
        missingMessageId.setMessageId("   ");
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, missingMessageId));

        InvoiceEvent missingTimestamp = approvedEvent();
        missingTimestamp.setEventTimestamp("   ");
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, missingTimestamp));

        InvoiceEvent missingInvoice = approvedEvent();
        missingInvoice.setInvoice(null);
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, missingInvoice));

        InvoiceEvent blankInvoiceId = approvedEvent();
        blankInvoiceId.getInvoice().setId("   ");
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, blankInvoiceId));

        InvoiceEvent zeroTotal = approvedEvent();
        zeroTotal.getInvoice().setTotalBam(BigDecimal.ZERO);
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, zeroTotal));

        InvoiceEvent missingRateSource = approvedEvent();
        missingRateSource.getInvoice().setRateSource(null);
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, missingRateSource));

        InvoiceEvent wrongApprovedReason = approvedEvent();
        wrongApprovedReason.setReason("OTHER");
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, wrongApprovedReason));

        InvoiceEvent wrongPendingReason = pendingEvent();
        wrongPendingReason.setReason("OTHER");
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_PENDING_APPROVAL, wrongPendingReason));

        InvoiceEvent negativeRetry = approvedEvent();
        setRetryCountField(negativeRetry, -1);
        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, negativeRetry));
    }

    @Test
    void mandatoryReturnThrowsPublicationException() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        provider.channelToCreate.returnOnPublish = true;
        RabbitMqApprovalEventPublisher publisher = publisher(provider);
        publisher.start();

        assertThrows(ApprovalEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, approvedEvent()));
    }

    @Test
    void credentialsAreAbsentFromDiagnostics() {
        RabbitMqApprovalEventPublisher publisher = publisher(new FakeConnectionProvider());

        assertFalse(publisher.toString().contains("secret"));
    }

    private static RabbitMqApprovalEventPublisher startedPublisher() throws Exception {
        RabbitMqApprovalEventPublisher publisher = publisher(new FakeConnectionProvider());
        publisher.start();
        return publisher;
    }

    private static RabbitMqApprovalEventPublisher publisher(FakeConnectionProvider provider) {
        return new RabbitMqApprovalEventPublisher(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.ROUTING_APPROVED,
                RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                5000,
                new InvoiceEventJsonCodec(),
                provider);
    }

    private static InvoiceEvent approvedEvent() {
        return new InvoiceEvent(
                "message-approved",
                "2026-06-22T12:00:00Z",
                InvoiceStatus.APPROVED,
                invoice(),
                List.of(),
                ApprovalEventFactory.REASON_AUTO_APPROVED,
                0);
    }

    private static InvoiceEvent pendingEvent() {
        return new InvoiceEvent(
                "message-pending",
                "2026-06-22T12:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice(),
                List.of(),
                ApprovalEventFactory.REASON_MANUAL_APPROVAL_REQUIRED,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                new BigDecimal("10.00"),
                RateSource.API);
    }

    private static void setRetryCountField(InvoiceEvent event, int retryCount) throws Exception {
        Field field = InvoiceEvent.class.getDeclaredField("retryCount");
        field.setAccessible(true);
        field.setInt(event, retryCount);
    }

    private static final class FakeConnectionProvider
            implements RabbitMqApprovalEventPublisher.PublisherConnectionProvider {
        private final FakeConnection connection = new FakeConnection();
        private FakeChannel channelToCreate = new FakeChannel();

        @Override
        public RabbitMqApprovalEventPublisher.PublisherConnection newConnection() {
            connection.channelToCreate = channelToCreate;
            return connection;
        }
    }

    private static final class FakeConnection implements RabbitMqApprovalEventPublisher.PublisherConnection {
        private final List<FakeChannel> channels = new java.util.ArrayList<>();
        private FakeChannel channelToCreate = new FakeChannel();

        @Override
        public RabbitMqApprovalEventPublisher.PublisherChannel createChannel() {
            FakeChannel channel = channelToCreate;
            channelToCreate = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeChannel implements RabbitMqApprovalEventPublisher.PublisherChannel {
        private String exchangeName;
        private String exchangeType;
        private boolean exchangeDurable;
        private boolean confirmSelected;
        private boolean mandatory;
        private String routingKey;
        private AMQP.BasicProperties properties;
        private byte[] body;
        private boolean waitedForConfirm;
        private boolean closed;
        private boolean returnOnPublish;
        private Consumer<RabbitMqApprovalEventPublisher.ReturnedMessage> returnListener;

        @Override
        public void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) {
            this.exchangeName = exchangeName;
            this.exchangeType = exchangeType;
            this.exchangeDurable = durable;
        }

        @Override
        public void confirmSelect() {
            confirmSelected = true;
        }

        @Override
        public void addReturnListener(Consumer<RabbitMqApprovalEventPublisher.ReturnedMessage> callback) {
            returnListener = callback;
        }

        @Override
        public void basicPublish(
                String exchangeName,
                String routingKey,
                boolean mandatory,
                AMQP.BasicProperties properties,
                byte[] body) {
            this.routingKey = routingKey;
            this.mandatory = mandatory;
            this.properties = properties;
            this.body = body;
            if (returnOnPublish && returnListener != null) {
                returnListener.accept(new RabbitMqApprovalEventPublisher.ReturnedMessage(
                        312,
                        "NO_ROUTE",
                        exchangeName,
                        routingKey));
            }
        }

        @Override
        public void waitForConfirmsOrDie(long timeoutMs) throws IOException, InterruptedException, TimeoutException {
            waitedForConfirm = true;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
