package org.unibl.etf.invoice.parser.messaging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.rabbitmq.client.AMQP;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class RabbitMqInvoiceEventPublisherTest {

    @Test
    void publishBeforeStartIsRejected() {
        RabbitMqInvoiceEventPublisher publisher = publisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event(InvoiceStatus.VALIDATED)));
    }

    @Test
    void repeatedStartIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class, publisher::start);
    }

    @Test
    void publishAfterCloseIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());
        publisher.close();

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event(InvoiceStatus.VALIDATED)));
    }

    @Test
    void repeatedCloseIsSafe() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(connection);

        assertDoesNotThrow(publisher::close);
        assertDoesNotThrow(publisher::close);
        assertEquals(1, connection.closeCount);
    }

    @Test
    void nullEventIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, null));
    }

    @Test
    void blankRoutingKeyIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish("   ", event(InvoiceStatus.VALIDATED)));
    }

    @Test
    void unsupportedRoutingKeyIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event(InvoiceStatus.ENRICHED)));
    }

    @Test
    void validatedStatusWithRejectedRoutingKeyIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_REJECTED, event(InvoiceStatus.VALIDATED)));
    }

    @Test
    void rejectedStatusWithValidatedRoutingKeyIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event(InvoiceStatus.REJECTED)));
    }

    @Test
    void missingMessageIdIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);
        event.setMessageId("   ");

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event));
    }

    @Test
    void missingTimestampIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);
        event.setEventTimestamp("   ");

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event));
    }

    @Test
    void missingInvoiceIsRejected() throws Exception {
        RabbitMqInvoiceEventPublisher publisher = startedPublisher(new FakeConnection());
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);
        event.setInvoice(null);

        assertThrows(InvoicePublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event));
    }

    private static RabbitMqInvoiceEventPublisher startedPublisher(FakeConnection connection)
            throws InvoicePublishingException {
        RabbitMqInvoiceEventPublisher publisher = publisher(connection);
        publisher.start();
        return publisher;
    }

    private static RabbitMqInvoiceEventPublisher publisher(FakeConnection connection) {
        return new RabbitMqInvoiceEventPublisher(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                1000,
                new InvoiceEventJsonCodec(),
                () -> connection);
    }

    private static InvoiceEvent event(InvoiceStatus status) {
        return new InvoiceEvent(
                "message-1",
                "2026-06-22T12:15:30Z",
                status,
                invoice(),
                List.of(),
                null,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "BAM",
                List.of(new InvoiceItem("Item", BigDecimal.ONE, BigDecimal.TEN)),
                BigDecimal.TEN,
                RateSource.CACHE);
    }

    private static final class FakeConnection implements RabbitMqInvoiceEventPublisher.PublisherConnection {
        private final List<FakeChannel> channels = new ArrayList<>();
        private int closeCount;

        @Override
        public RabbitMqInvoiceEventPublisher.PublisherChannel createChannel() {
            FakeChannel channel = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close() {
            closeCount++;
        }
    }

    private static final class FakeChannel implements RabbitMqInvoiceEventPublisher.PublisherChannel {
        @Override
        public void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) {
        }

        @Override
        public void confirmSelect() {
        }

        @Override
        public void addReturnListener(Consumer<RabbitMqInvoiceEventPublisher.ReturnedMessage> callback) {
        }

        @Override
        public void basicPublish(
                String exchangeName,
                String routingKey,
                boolean mandatory,
                AMQP.BasicProperties properties,
                byte[] body) {
        }

        @Override
        public void waitForConfirmsOrDie(long timeoutMs) throws IOException, InterruptedException, TimeoutException {
        }

        @Override
        public void close() {
        }
    }
}
