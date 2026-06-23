package org.unibl.etf.invoice.enrichment.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

class RabbitMqValidatedInvoiceConsumerIntegrationTest {
    private static final String INTEGRATION_TESTS_PROPERTY = "rabbitmq.integration.tests";
    private static final int WAIT_SECONDS = 10;

    @Test
    void successfulValidEventIsAcknowledged() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        ConnectionFactory factory = connectionFactory(config);
        CountDownLatch handled = new CountDownLatch(1);
        AtomicReference<InvoiceEvent> received = new AtomicReference<>();

        try (Connection connection = factory.newConnection("enrichment-service-consumer-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqValidatedInvoiceConsumer consumer = consumer(config, topology, factory, event -> {
                received.set(event);
                handled.countDown();
            });
            try {
                consumer.start();
                publish(channel, topology, new InvoiceEventJsonCodec().serialize(event(InvoiceStatus.VALIDATED)));

                assertTrue(handled.await(WAIT_SECONDS, TimeUnit.SECONDS));
                assertEquals("message-1", received.get().getMessageId());
                awaitQueueEmpty(channel, topology.queueName());
            } finally {
                consumer.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void malformedJsonIsRejectedWithoutRequeue() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        ConnectionFactory factory = connectionFactory(config);
        AtomicInteger handled = new AtomicInteger();

        try (Connection connection = factory.newConnection("enrichment-service-consumer-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqValidatedInvoiceConsumer consumer = consumer(config, topology, factory,
                    event -> handled.incrementAndGet());
            try {
                consumer.start();
                publish(channel, topology, "{malformed".getBytes(StandardCharsets.UTF_8));

                awaitQueueEmpty(channel, topology.queueName());
                assertEquals(0, handled.get());
            } finally {
                consumer.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void temporaryHandlerFailureCanBeRequeuedAndThenAcknowledged() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        ConnectionFactory factory = connectionFactory(config);
        CountDownLatch handled = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();

        try (Connection connection = factory.newConnection("enrichment-service-consumer-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqValidatedInvoiceConsumer consumer = consumer(config, topology, factory, event -> {
                int attempt = attempts.incrementAndGet();
                if (attempt == 1) {
                    throw new InvoiceEventHandlingException("temporary", true);
                }
                handled.countDown();
            });
            try {
                consumer.start();
                publish(channel, topology, new InvoiceEventJsonCodec().serialize(event(InvoiceStatus.VALIDATED)));

                assertTrue(handled.await(WAIT_SECONDS, TimeUnit.SECONDS));
                assertTrue(attempts.get() >= 2);
                awaitQueueEmpty(channel, topology.queueName());
            } finally {
                consumer.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void permanentHandlerFailureIsRejectedWithoutRequeue() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        ConnectionFactory factory = connectionFactory(config);
        CountDownLatch handled = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();

        try (Connection connection = factory.newConnection("enrichment-service-consumer-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqValidatedInvoiceConsumer consumer = consumer(config, topology, factory, event -> {
                attempts.incrementAndGet();
                handled.countDown();
                throw new InvoiceEventHandlingException("permanent", false);
            });
            try {
                consumer.start();
                publish(channel, topology, new InvoiceEventJsonCodec().serialize(event(InvoiceStatus.VALIDATED)));

                assertTrue(handled.await(WAIT_SECONDS, TimeUnit.SECONDS));
                awaitQueueEmpty(channel, topology.queueName());
                assertEquals(1, attempts.get());
            } finally {
                consumer.close();
                cleanup(channel, topology);
            }
        }
    }

    private static void assumeRabbitMqIntegrationEnabled() {
        assumeTrue(Boolean.getBoolean(INTEGRATION_TESTS_PROPERTY),
                "RabbitMQ integration tests require -D" + INTEGRATION_TESTS_PROPERTY + "=true");
    }

    private static ConnectionFactory connectionFactory(EnrichmentConfig config) {
        assumeFalse("guest".equals(config.getRabbitMqUsername())
                && config.getRabbitMqPassword().filter("guest"::equals).isPresent(), "guest/guest is not allowed");
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(config.getRabbitMqHost());
        factory.setPort(config.getRabbitMqPort());
        factory.setVirtualHost(config.getRabbitMqVirtualHost());
        factory.setUsername(config.getRabbitMqUsername());
        config.getRabbitMqPassword().ifPresent(factory::setPassword);
        factory.setConnectionTimeout(config.getRabbitMqConnectionTimeoutMs());
        factory.setRequestedHeartbeat(config.getRabbitMqRequestedHeartbeatSeconds());
        factory.setAutomaticRecoveryEnabled(true);
        factory.setTopologyRecoveryEnabled(true);
        return factory;
    }

    private static RabbitMqValidatedInvoiceConsumer consumer(
            EnrichmentConfig config,
            TestTopology topology,
            ConnectionFactory factory,
            InvoiceEventHandler handler) {
        return new RabbitMqValidatedInvoiceConsumer(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                topology.exchangeName(),
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                topology.queueName(),
                topology.routingKey(),
                config.getRabbitMqConsumerPrefetch(),
                1,
                config.getRabbitMqShutdownTimeoutMs(),
                handler,
                new InvoiceEventJsonCodec(),
                () -> new TestConsumerConnection(factory.newConnection("enrichment-service-consumer-integration")));
    }

    private static void publish(Channel channel, TestTopology topology, byte[] body) throws Exception {
        channel.confirmSelect();
        AMQP.BasicProperties properties = new AMQP.BasicProperties.Builder()
                .deliveryMode(2)
                .contentType("application/json")
                .contentEncoding("UTF-8")
                .messageId("message-1")
                .type(topology.routingKey())
                .build();
        channel.basicPublish(topology.exchangeName(), topology.routingKey(), true, properties, body);
        channel.waitForConfirmsOrDie(5000);
    }

    private static void awaitQueueEmpty(Channel channel, String queueName) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (channel.queueDeclarePassive(queueName).getMessageCount() == 0) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        assertEquals(0, channel.queueDeclarePassive(queueName).getMessageCount());
    }

    private static void cleanup(Channel channel, TestTopology topology) throws Exception {
        channel.queueDelete(topology.queueName());
        channel.exchangeDelete(topology.exchangeName());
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

    private record TestTopology(String exchangeName, String queueName, String routingKey) {
        private static TestTopology unique() {
            String suffix = UUID.randomUUID().toString();
            return new TestTopology(
                    "test.enrichment.events." + suffix,
                    "test.q.enrichment.validated." + suffix,
                    "test.invoices.validated." + suffix);
        }
    }

    private static final class TestConsumerConnection implements RabbitMqValidatedInvoiceConsumer.ConsumerConnection {
        private final Connection connection;

        private TestConsumerConnection(Connection connection) {
            this.connection = connection;
        }

        @Override
        public RabbitMqValidatedInvoiceConsumer.ConsumerChannel createChannel() throws IOException {
            return new TestConsumerChannel(connection.createChannel());
        }

        @Override
        public void close(int timeoutMs) throws IOException {
            connection.close(timeoutMs);
        }
    }

    private static final class TestConsumerChannel implements RabbitMqValidatedInvoiceConsumer.ConsumerChannel {
        private final Channel channel;

        private TestConsumerChannel(Channel channel) {
            this.channel = channel;
        }

        @Override
        public void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) throws IOException {
            channel.exchangeDeclare(exchangeName, exchangeType, durable, autoDelete, internal, Collections.emptyMap());
        }

        @Override
        public void queueDeclare(String queueName, boolean durable, boolean exclusive, boolean autoDelete)
                throws IOException {
            channel.queueDeclare(queueName, durable, exclusive, autoDelete, null);
        }

        @Override
        public void queueBind(String queueName, String exchangeName, String routingKey) throws IOException {
            channel.queueBind(queueName, exchangeName, routingKey);
        }

        @Override
        public void basicQos(int prefetch) throws IOException {
            channel.basicQos(prefetch);
        }

        @Override
        public String basicConsume(
                String queueName,
                boolean autoAck,
                RabbitMqValidatedInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback,
                RabbitMqValidatedInvoiceConsumer.ConsumerCancelCallback cancelCallback) throws IOException {
            return channel.basicConsume(
                    queueName,
                    autoAck,
                    (consumerTag, delivery) -> deliveryCallback.handle(new RabbitMqValidatedInvoiceConsumer.ConsumerDelivery(
                            delivery.getEnvelope().getDeliveryTag(),
                            delivery.getEnvelope().getRoutingKey(),
                            delivery.getEnvelope().isRedeliver(),
                            delivery.getBody(),
                            delivery.getProperties().getMessageId())),
                    cancelCallback::handle);
        }

        @Override
        public void basicAck(long deliveryTag, boolean multiple) throws IOException {
            channel.basicAck(deliveryTag, multiple);
        }

        @Override
        public void basicReject(long deliveryTag, boolean requeue) throws IOException {
            channel.basicReject(deliveryTag, requeue);
        }

        @Override
        public void basicNack(long deliveryTag, boolean multiple, boolean requeue) throws IOException {
            channel.basicNack(deliveryTag, multiple, requeue);
        }

        @Override
        public void basicCancel(String consumerTag) throws IOException {
            channel.basicCancel(consumerTag);
        }

        @Override
        public void close() throws IOException {
            try {
                channel.close();
            } catch (TimeoutException e) {
                throw new IOException("Timed out while closing RabbitMQ channel", e);
            }
        }
    }
}
