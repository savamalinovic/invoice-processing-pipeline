package org.unibl.etf.invoice.enrichment.messaging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

class RabbitMqValidatedInvoiceConsumerTest {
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
                () -> new RabbitMqValidatedInvoiceConsumer(
                        "127.0.0.1",
                        5672,
                        "/invoice-processing",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.QUEUE_ENRICHMENT_VALIDATED,
                        RabbitMqTopology.ROUTING_VALIDATED,
                        10,
                        1,
                        1000,
                        event -> { },
                        new InvoiceEventJsonCodec(),
                        null));
    }

    @Test
    void repeatedStartIsRejected() throws Exception {
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), new FakeConnection(),
                event -> { });

        consumer.start();

        assertThrows(InvoiceConsumerException.class, consumer::start);
    }

    @Test
    void startAfterCloseIsRejected() {
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), new FakeConnection(),
                event -> { });

        consumer.close();

        assertThrows(InvoiceConsumerException.class, consumer::start);
    }

    @Test
    void repeatedCloseIsSafe() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection, event -> { });
        consumer.start();

        assertDoesNotThrow(consumer::close);
        assertDoesNotThrow(consumer::close);

        assertEquals(1, connection.closeCount);
    }

    @Test
    void productionTopologyUsesSharedConstants() throws Exception {
        FakeConnection connection = new FakeConnection();
        EnrichmentConfig config = new EnrichmentConfig();
        RabbitMqValidatedInvoiceConsumer consumer = new RabbitMqValidatedInvoiceConsumer(
                config,
                event -> { },
                new InvoiceEventJsonCodec(),
                () -> connection);

        consumer.start();

        FakeChannel channel = connection.channels.getFirst();
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE, channel.exchangeName);
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE_TYPE, channel.exchangeType);
        assertTrue(channel.exchangeDurable);
        assertFalse(channel.exchangeAutoDelete);
        assertEquals(RabbitMqTopology.QUEUE_ENRICHMENT_VALIDATED, channel.queueName);
        assertTrue(channel.queueDurable);
        assertFalse(channel.queueExclusive);
        assertFalse(channel.queueAutoDelete);
        assertEquals(RabbitMqTopology.ROUTING_VALIDATED, channel.bindingRoutingKey);
        assertEquals(10, channel.prefetch);
        assertFalse(channel.autoAck);
    }

    @Test
    void textualDiagnosticsDoNotContainPassword() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "top-secret");
        EnrichmentConfig config = new EnrichmentConfig();
        RabbitMqValidatedInvoiceConsumer consumer = new RabbitMqValidatedInvoiceConsumer(
                config,
                event -> { },
                new InvoiceEventJsonCodec(),
                () -> new FakeConnection());

        assertFalse(config.toString().contains("top-secret"));
        assertFalse(consumer.toString().contains("top-secret"));
    }

    @Test
    void validDeliveryInvokesHandlerAndAcknowledges() throws Exception {
        FakeConnection connection = new FakeConnection();
        AtomicReference<InvoiceEvent> handled = new AtomicReference<>();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection, handled::set);
        consumer.start();

        connection.channels.getFirst().deliver(validDelivery());

        assertNotNull(handled.get());
        assertEquals(1, connection.channels.getFirst().ackCount);
        assertEquals(0, connection.channels.getFirst().rejectCount);
        assertEquals(0, connection.channels.getFirst().nackCount);
    }

    @Test
    void malformedJsonIsRejectedWithoutHandlerInvocation() throws Exception {
        FakeConnection connection = new FakeConnection();
        AtomicInteger handled = new AtomicInteger();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> handled.incrementAndGet());
        consumer.start();

        connection.channels.getFirst().deliver(new RabbitMqValidatedInvoiceConsumer.ConsumerDelivery(
                11L,
                RabbitMqTopology.ROUTING_VALIDATED,
                false,
                "{malformed".getBytes(StandardCharsets.UTF_8),
                "message-1"));

        assertEquals(0, handled.get());
        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    @Test
    void wrongRoutingKeyIsRejectedBeforeDeserialization() throws Exception {
        FakeConnection connection = new FakeConnection();
        AtomicInteger handled = new AtomicInteger();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> handled.incrementAndGet());
        consumer.start();

        connection.channels.getFirst().deliver(new RabbitMqValidatedInvoiceConsumer.ConsumerDelivery(
                12L,
                RabbitMqTopology.ROUTING_REJECTED,
                false,
                "{}".getBytes(StandardCharsets.UTF_8),
                "message-1"));

        assertEquals(0, handled.get());
        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    @Test
    void temporaryHandlerFailureIsNackedWithRequeue() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> {
                    throw new InvoiceEventHandlingException("temporary", true);
                });
        consumer.start();

        connection.channels.getFirst().deliver(validDelivery());

        assertEquals(1, connection.channels.getFirst().nackCount);
        assertTrue(connection.channels.getFirst().lastNackRequeue);
    }

    @Test
    void permanentHandlerFailureIsRejectedWithoutRequeue() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> {
                    throw new InvoiceEventHandlingException("permanent", false);
                });
        consumer.start();

        connection.channels.getFirst().deliver(validDelivery());

        assertEquals(1, connection.channels.getFirst().rejectCount);
        assertFalse(connection.channels.getFirst().lastRejectRequeue);
    }

    @Test
    void runtimeHandlerFailureIsNackedWithRequeue() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqValidatedInvoiceConsumer consumer = consumer(new InvoiceEventJsonCodec(), connection,
                event -> {
                    throw new IllegalStateException("boom");
                });
        consumer.start();

        connection.channels.getFirst().deliver(validDelivery());

        assertEquals(1, connection.channels.getFirst().nackCount);
        assertTrue(connection.channels.getFirst().lastNackRequeue);
    }

    private static RabbitMqValidatedInvoiceConsumer consumer(
            InvoiceEventJsonCodec jsonCodec,
            FakeConnection connection,
            InvoiceEventHandler handler) {
        return new RabbitMqValidatedInvoiceConsumer(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_ENRICHMENT_VALIDATED,
                RabbitMqTopology.ROUTING_VALIDATED,
                10,
                1,
                1000,
                handler,
                jsonCodec,
                () -> connection);
    }

    private static RabbitMqValidatedInvoiceConsumer.ConsumerDelivery validDelivery() throws Exception {
        byte[] body = new InvoiceEventJsonCodec().serialize(event(InvoiceStatus.VALIDATED));
        return new RabbitMqValidatedInvoiceConsumer.ConsumerDelivery(
                10L,
                RabbitMqTopology.ROUTING_VALIDATED,
                false,
                body,
                "message-1");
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

    private static final class FakeConnection implements RabbitMqValidatedInvoiceConsumer.ConsumerConnection {
        private final List<FakeChannel> channels = new ArrayList<>();
        private int closeCount;

        @Override
        public RabbitMqValidatedInvoiceConsumer.ConsumerChannel createChannel() {
            FakeChannel channel = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close(int timeoutMs) {
            closeCount++;
        }
    }

    private static final class FakeChannel implements RabbitMqValidatedInvoiceConsumer.ConsumerChannel {
        private String exchangeName;
        private String exchangeType;
        private boolean exchangeDurable;
        private boolean exchangeAutoDelete;
        private String queueName;
        private boolean queueDurable;
        private boolean queueExclusive;
        private boolean queueAutoDelete;
        private String bindingRoutingKey;
        private int prefetch;
        private boolean autoAck;
        private RabbitMqValidatedInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback;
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
            this.prefetch = prefetch;
        }

        @Override
        public String basicConsume(
                String queueName,
                boolean autoAck,
                RabbitMqValidatedInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback,
                RabbitMqValidatedInvoiceConsumer.ConsumerCancelCallback cancelCallback) {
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

        private void deliver(RabbitMqValidatedInvoiceConsumer.ConsumerDelivery delivery) throws IOException {
            deliveryCallback.handle(delivery);
        }
    }
}
