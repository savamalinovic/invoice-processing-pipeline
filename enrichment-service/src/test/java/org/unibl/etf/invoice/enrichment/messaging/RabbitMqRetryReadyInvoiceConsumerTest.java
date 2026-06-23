package org.unibl.etf.invoice.enrichment.messaging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

class RabbitMqRetryReadyInvoiceConsumerTest {
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private String previousRabbitMqPassword;

    @BeforeEach
    void saveSystemProperties() {
        previousRabbitMqPassword = System.getProperty(RABBITMQ_PASSWORD_KEY);
        System.clearProperty(RABBITMQ_PASSWORD_KEY);
    }

    @AfterEach
    void restoreSystemProperties() {
        if (previousRabbitMqPassword == null) {
            System.clearProperty(RABBITMQ_PASSWORD_KEY);
        } else {
            System.setProperty(RABBITMQ_PASSWORD_KEY, previousRabbitMqPassword);
        }
    }

    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class, () -> consumer(null, new FakeConnection(), event -> { }));
        assertThrows(NullPointerException.class, () -> consumer(new InvoiceEventJsonCodec(), new FakeConnection(), null));
        assertThrows(NullPointerException.class,
                () -> new RabbitMqRetryReadyInvoiceConsumer(
                        "127.0.0.1",
                        5672,
                        "/invoice-processing",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY,
                        RabbitMqTopology.ROUTING_RETRY_READY,
                        10,
                        1,
                        1000,
                        event -> { },
                        new InvoiceEventJsonCodec(),
                        null));
    }

    @Test
    void productionTopologyUsesSharedConstants() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqRetryReadyInvoiceConsumer consumer = new RabbitMqRetryReadyInvoiceConsumer(
                new EnrichmentConfig(),
                event -> { },
                new InvoiceEventJsonCodec(),
                () -> connection);

        consumer.start();

        FakeChannel channel = connection.channels.getFirst();
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE, channel.exchangeName);
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE_TYPE, channel.exchangeType);
        assertTrue(channel.exchangeDurable);
        assertFalse(channel.exchangeAutoDelete);
        assertEquals(RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY, channel.queueName);
        assertTrue(channel.queueDurable);
        assertFalse(channel.queueExclusive);
        assertFalse(channel.queueAutoDelete);
        assertEquals(RabbitMqTopology.ROUTING_RETRY_READY, channel.bindingRoutingKey);
        assertFalse(channel.autoAck);
    }

    @Test
    void repeatedStartIsRejected() throws Exception {
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), new FakeConnection(),
                event -> { });

        consumer.start();

        assertThrows(InvoiceConsumerException.class, consumer::start);
    }

    @Test
    void startAfterCloseIsRejected() {
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), new FakeConnection(),
                event -> { });

        consumer.close();

        assertThrows(InvoiceConsumerException.class, consumer::start);
    }

    @Test
    void repeatedCloseIsSafe() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection, event -> { });
        consumer.start();

        assertDoesNotThrow(consumer::close);
        assertDoesNotThrow(consumer::close);

        assertEquals(1, connection.closeCount);
    }

    @Test
    void textualDiagnosticsDoNotContainPassword() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "top-secret");
        EnrichmentConfig config = new EnrichmentConfig();
        RabbitMqRetryReadyInvoiceConsumer consumer = new RabbitMqRetryReadyInvoiceConsumer(
                config,
                event -> { },
                new InvoiceEventJsonCodec(),
                () -> new FakeConnection());

        assertFalse(config.toString().contains("top-secret"));
        assertFalse(consumer.toString().contains("top-secret"));
    }

    @Test
    void validRetryReadyDeliveryInvokesHandlerAndAcknowledges() throws Exception {
        FakeConnection connection = new FakeConnection();
        AtomicInteger handled = new AtomicInteger();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> handled.incrementAndGet());
        consumer.start();

        connection.channels.getFirst().deliver(delivery(event(InvoiceStatus.RETRY, 1)));

        assertEquals(1, handled.get());
        assertEquals(1, connection.channels.getFirst().ackCount);
        assertEquals(0, connection.channels.getFirst().rejectCount);
        assertEquals(0, connection.channels.getFirst().nackCount);
    }

    @Test
    void wrongRoutingKeyIsRejectedBeforeDeserialization() throws Exception {
        FakeConnection connection = new FakeConnection();
        AtomicInteger handled = new AtomicInteger();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> handled.incrementAndGet());
        consumer.start();

        connection.channels.getFirst().deliver(new RabbitMqRetryReadyInvoiceConsumer.ConsumerDelivery(
                12L,
                RabbitMqTopology.ROUTING_RETRY,
                false,
                "{}".getBytes(StandardCharsets.UTF_8),
                "message-1"));

        assertEquals(0, handled.get());
        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection, event -> { });
        consumer.start();

        connection.channels.getFirst().deliver(new RabbitMqRetryReadyInvoiceConsumer.ConsumerDelivery(
                11L,
                RabbitMqTopology.ROUTING_RETRY_READY,
                false,
                "{malformed".getBytes(StandardCharsets.UTF_8),
                "message-1"));

        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    @Test
    void nonRetryStatusIsRejected() throws Exception {
        assertRejectedWithoutHandler(event(InvoiceStatus.VALIDATED, 0));
    }

    @Test
    void retryCountMustBePositive() throws Exception {
        assertRejectedWithoutHandler(event(InvoiceStatus.RETRY, 0));
    }

    @Test
    void messageIdMustBeNonblank() throws Exception {
        InvoiceEvent event = event(InvoiceStatus.RETRY, 1);
        event.setMessageId("   ");

        assertRejectedWithoutHandler(event);
    }

    @Test
    void invoiceMustBePresent() throws Exception {
        InvoiceEvent event = event(InvoiceStatus.RETRY, 1);
        event.setInvoice(null);

        assertRejectedWithoutHandler(event);
    }

    @Test
    void temporaryHandlerFailureIsNackedWithRequeue() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> {
                    throw new InvoiceEventHandlingException("temporary", true);
                });
        consumer.start();

        connection.channels.getFirst().deliver(delivery(event(InvoiceStatus.RETRY, 1)));

        assertEquals(1, connection.channels.getFirst().nackCount);
        assertTrue(connection.channels.getFirst().lastNackRequeue);
    }

    @Test
    void permanentHandlerFailureIsRejectedWithoutRequeue() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> {
                    throw new InvoiceEventHandlingException("permanent", false);
                });
        consumer.start();

        connection.channels.getFirst().deliver(delivery(event(InvoiceStatus.RETRY, 1)));

        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    @Test
    void runtimeHandlerFailureIsNackedWithRequeue() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> {
                    throw new IllegalStateException("boom");
                });
        consumer.start();

        connection.channels.getFirst().deliver(delivery(event(InvoiceStatus.RETRY, 1)));

        assertEquals(1, connection.channels.getFirst().nackCount);
        assertTrue(connection.channels.getFirst().lastNackRequeue);
    }

    private static void assertRejectedWithoutHandler(InvoiceEvent event) throws Exception {
        FakeConnection connection = new FakeConnection();
        AtomicInteger handled = new AtomicInteger();
        RabbitMqRetryReadyInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                ignored -> handled.incrementAndGet());
        consumer.start();

        connection.channels.getFirst().deliver(delivery(event));

        assertEquals(0, handled.get());
        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    private static RabbitMqRetryReadyInvoiceConsumer consumer(
            InvoiceEventJsonCodec jsonCodec,
            FakeConnection connection,
            InvoiceEventHandler handler) {
        return new RabbitMqRetryReadyInvoiceConsumer(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY,
                RabbitMqTopology.ROUTING_RETRY_READY,
                10,
                1,
                1000,
                handler,
                jsonCodec,
                () -> connection);
    }

    private static RabbitMqRetryReadyInvoiceConsumer.ConsumerDelivery delivery(InvoiceEvent event) throws Exception {
        return new RabbitMqRetryReadyInvoiceConsumer.ConsumerDelivery(
                10L,
                RabbitMqTopology.ROUTING_RETRY_READY,
                false,
                new InvoiceEventJsonCodec().serialize(event),
                event.getMessageId());
    }

    private static InvoiceEvent event(InvoiceStatus status, int retryCount) {
        return new InvoiceEvent(
                "message-1",
                "2026-06-22T12:15:30Z",
                status,
                invoice(),
                List.of(),
                null,
                retryCount);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "BAM",
                List.of(new InvoiceItem("Item", BigDecimal.ONE, BigDecimal.TEN)),
                null,
                null);
    }

    private static final class FakeConnection implements RabbitMqRetryReadyInvoiceConsumer.ConsumerConnection {
        private final List<FakeChannel> channels = new ArrayList<>();
        private int closeCount;

        @Override
        public RabbitMqRetryReadyInvoiceConsumer.ConsumerChannel createChannel() {
            FakeChannel channel = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close(int timeoutMs) {
            closeCount++;
        }
    }

    private static final class FakeChannel implements RabbitMqRetryReadyInvoiceConsumer.ConsumerChannel {
        private String exchangeName;
        private String exchangeType;
        private boolean exchangeDurable;
        private boolean exchangeAutoDelete;
        private String queueName;
        private boolean queueDurable;
        private boolean queueExclusive;
        private boolean queueAutoDelete;
        private String bindingRoutingKey;
        private boolean autoAck;
        private RabbitMqRetryReadyInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback;
        private int ackCount;
        private int rejectCount;
        private int nackCount;
        private boolean lastRejectRequeue;
        private boolean lastNackRequeue;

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
            this.exchangeAutoDelete = autoDelete;
        }

        @Override
        public void queueDeclare(String queueName, boolean durable, boolean exclusive, boolean autoDelete) {
            this.queueName = queueName;
            this.queueDurable = durable;
            this.queueExclusive = exclusive;
            this.queueAutoDelete = autoDelete;
        }

        @Override
        public void queueBind(String queueName, String exchangeName, String routingKey) {
            this.bindingRoutingKey = routingKey;
        }

        @Override
        public void basicQos(int prefetch) {
        }

        @Override
        public String basicConsume(
                String queueName,
                boolean autoAck,
                RabbitMqRetryReadyInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback,
                RabbitMqRetryReadyInvoiceConsumer.ConsumerCancelCallback cancelCallback) {
            this.autoAck = autoAck;
            this.deliveryCallback = deliveryCallback;
            return "consumer-1";
        }

        @Override
        public void basicAck(long deliveryTag, boolean multiple) {
            ackCount++;
        }

        @Override
        public void basicReject(long deliveryTag, boolean requeue) {
            rejectCount++;
            lastRejectRequeue = requeue;
        }

        @Override
        public void basicNack(long deliveryTag, boolean multiple, boolean requeue) {
            nackCount++;
            lastNackRequeue = requeue;
        }

        @Override
        public void basicCancel(String consumerTag) {
        }

        @Override
        public void close() {
        }

        private void deliver(RabbitMqRetryReadyInvoiceConsumer.ConsumerDelivery delivery) throws IOException {
            deliveryCallback.handle(delivery);
        }
    }
}
