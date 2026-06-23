package org.unibl.etf.invoice.approvalclient.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.rabbitmq.client.AMQP;

import org.unibl.etf.invoice.approvalclient.processing.ManualDecisionEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class RabbitMqManualDecisionPublisherTest {
    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class,
                () -> new RabbitMqManualDecisionPublisher(
                        "host",
                        5672,
                        "/",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.ROUTING_APPROVED,
                        RabbitMqTopology.ROUTING_REJECTED,
                        5000,
                        null,
                        new FakeConnectionProvider()));
        assertThrows(NullPointerException.class,
                () -> new RabbitMqManualDecisionPublisher(
                        "host",
                        5672,
                        "/",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.ROUTING_APPROVED,
                        RabbitMqTopology.ROUTING_REJECTED,
                        5000,
                        new InvoiceEventJsonCodec(),
                        null));
    }

    @Test
    void lifecycleValidationWorks() {
        RabbitMqManualDecisionPublisher publisher = publisher(new FakeConnectionProvider());

        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, approvedEvent()));
        publisher.close();
        publisher.close();
        assertThrows(ManualDecisionPublishingException.class, publisher::start);
    }

    @Test
    void publishesPersistentMandatoryJsonWithTopologyConstants() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqManualDecisionPublisher publisher = publisher(provider);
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
        assertTrue(channel.body.length > 0);
    }

    @Test
    void unsupportedOrMismatchedEventsAreRejected() throws Exception {
        RabbitMqManualDecisionPublisher publisher = startedPublisher();

        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_PENDING_APPROVAL, approvedEvent()));
        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish("it.unsupported.route", approvedEvent()));
        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, rejectedEvent()));
        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_REJECTED, pendingEvent()));

        InvoiceEvent badReason = rejectedEvent();
        badReason.setReason("MANUAL_REJECTED:   ");
        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_REJECTED, badReason));
    }

    @Test
    void mandatoryReturnThrowsPublicationExceptionAndDiagnosticsHideCredentials() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        provider.channelToCreate.returnOnPublish = true;
        RabbitMqManualDecisionPublisher publisher = publisher(provider);
        publisher.start();

        assertThrows(ManualDecisionPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_APPROVED, approvedEvent()));
        assertFalse(publisher.toString().contains("secret"));
    }

    private static RabbitMqManualDecisionPublisher startedPublisher() throws Exception {
        RabbitMqManualDecisionPublisher publisher = publisher(new FakeConnectionProvider());
        publisher.start();
        return publisher;
    }

    private static RabbitMqManualDecisionPublisher publisher(FakeConnectionProvider provider) {
        return new RabbitMqManualDecisionPublisher(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.ROUTING_APPROVED,
                RabbitMqTopology.ROUTING_REJECTED,
                5000,
                new InvoiceEventJsonCodec(),
                provider);
    }

    private static InvoiceEvent approvedEvent() {
        return new InvoiceEvent(
                "message-approved",
                "2026-06-23T12:00:00Z",
                InvoiceStatus.APPROVED,
                invoice(),
                List.of(),
                ManualDecisionEventFactory.REASON_MANUAL_APPROVED,
                0);
    }

    private static InvoiceEvent rejectedEvent() {
        return new InvoiceEvent(
                "message-rejected",
                "2026-06-23T12:00:00Z",
                InvoiceStatus.REJECTED,
                invoice(),
                List.of(),
                "MANUAL_REJECTED: reason",
                0);
    }

    private static InvoiceEvent pendingEvent() {
        return new InvoiceEvent(
                "message-pending",
                "2026-06-23T12:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice(),
                List.of(),
                ManualDecisionEventFactory.REASON_MANUAL_APPROVAL_REQUIRED,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                new BigDecimal("10.00"),
                RateSource.API);
    }

    private static final class FakeConnectionProvider
            implements RabbitMqManualDecisionPublisher.PublisherConnectionProvider {
        private final FakeConnection connection = new FakeConnection();
        private FakeChannel channelToCreate = new FakeChannel();

        @Override
        public RabbitMqManualDecisionPublisher.PublisherConnection newConnection() {
            connection.channelToCreate = channelToCreate;
            return connection;
        }
    }

    private static final class FakeConnection implements RabbitMqManualDecisionPublisher.PublisherConnection {
        private final List<FakeChannel> channels = new ArrayList<>();
        private FakeChannel channelToCreate = new FakeChannel();

        @Override
        public RabbitMqManualDecisionPublisher.PublisherChannel createChannel() {
            FakeChannel channel = channelToCreate;
            channelToCreate = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeChannel implements RabbitMqManualDecisionPublisher.PublisherChannel {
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
        private Consumer<RabbitMqManualDecisionPublisher.ReturnedMessage> returnListener;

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
        public void addReturnListener(Consumer<RabbitMqManualDecisionPublisher.ReturnedMessage> callback) {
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
                returnListener.accept(new RabbitMqManualDecisionPublisher.ReturnedMessage(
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
