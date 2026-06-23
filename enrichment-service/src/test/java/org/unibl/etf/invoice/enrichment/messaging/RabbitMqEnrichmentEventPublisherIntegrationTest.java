package org.unibl.etf.invoice.enrichment.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

class RabbitMqEnrichmentEventPublisherIntegrationTest {
    private static final String INTEGRATION_TESTS_PROPERTY = "rabbitmq.integration.tests";
    private static final int WAIT_SECONDS = 10;
    private static final int TEST_RETRY_DELAY_MS = 300;

    @Test
    void enrichedPublicationIsPersistentJsonAndConfirmed() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        ConnectionFactory factory = connectionFactory(config);
        InvoiceEventJsonCodec codec = new InvoiceEventJsonCodec();

        try (Connection connection = factory.newConnection("enrichment-publisher-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqEnrichmentEventPublisher publisher = publisher(config, topology);
            try {
                publisher.start();
                channel.queueDeclare(topology.enrichedQueue(), false, true, true, Collections.emptyMap());
                channel.queueBind(topology.enrichedQueue(), topology.exchange(), topology.enrichedRoutingKey());

                InvoiceEvent sent = event(InvoiceStatus.ENRICHED);
                publisher.publish(topology.enrichedRoutingKey(), sent);

                GetResponse response = awaitMessage(channel, topology.enrichedQueue());
                assertEquals(topology.enrichedRoutingKey(), response.getEnvelope().getRoutingKey());
                assertProperties(response.getProps(), topology.enrichedRoutingKey(), sent);
                assertEquals(sent, codec.deserialize(response.getBody()));
            } finally {
                publisher.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void retryPublicationUsesDelayQueueAndDeadLettersToReadyQueue() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        InvoiceEventJsonCodec codec = new InvoiceEventJsonCodec();

        try (Connection connection = connectionFactory(config).newConnection("enrichment-publisher-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqEnrichmentEventPublisher publisher = publisher(config, topology);
            try {
                publisher.start();

                InvoiceEvent sent = event(InvoiceStatus.RETRY);
                publisher.publish(topology.retryRoutingKey(), sent);

                if (channel.basicGet(topology.retryReadyQueue(), true) != null) {
                    throw new AssertionError("Retry-ready queue received message before delay elapsed");
                }

                GetResponse response = awaitMessage(channel, topology.retryReadyQueue());
                assertEquals(topology.retryReadyRoutingKey(), response.getEnvelope().getRoutingKey());
                InvoiceEvent received = codec.deserialize(response.getBody());
                assertEquals(InvoiceStatus.RETRY, received.getStatus());
                assertEquals(sent.getRetryCount(), received.getRetryCount());
                assertEquals(sent, received);
                Map<String, Object> headers = response.getProps().getHeaders();
                assertNotNull(headers);
                assertTrue(headers.containsKey("retry-count"));
            } finally {
                publisher.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void failedPublicationCanBeConsumed() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();
        InvoiceEventJsonCodec codec = new InvoiceEventJsonCodec();

        try (Connection connection = connectionFactory(config).newConnection("enrichment-publisher-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqEnrichmentEventPublisher publisher = publisher(config, topology);
            try {
                publisher.start();
                channel.queueDeclare(topology.failedQueue(), false, true, true, Collections.emptyMap());
                channel.queueBind(topology.failedQueue(), topology.exchange(), topology.failedRoutingKey());

                InvoiceEvent sent = event(InvoiceStatus.FAILED);
                publisher.publish(topology.failedRoutingKey(), sent);

                GetResponse response = awaitMessage(channel, topology.failedQueue());
                assertEquals(topology.failedRoutingKey(), response.getEnvelope().getRoutingKey());
                assertEquals(sent, codec.deserialize(response.getBody()));
            } finally {
                publisher.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void mandatoryUnroutablePublicationFails() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();

        try (Connection connection = connectionFactory(config).newConnection("enrichment-publisher-integration-test");
                Channel channel = connection.createChannel()) {
            RabbitMqEnrichmentEventPublisher publisher = publisher(config, topology);
            try {
                publisher.start();

                assertThrows(InvoiceEventPublishingException.class,
                        () -> publisher.publish(topology.enrichedRoutingKey(), event(InvoiceStatus.ENRICHED)));
            } finally {
                publisher.close();
                cleanup(channel, topology);
            }
        }
    }

    @Test
    void incompatibleRetryQueueFailsStartupClearly() throws Exception {
        assumeRabbitMqIntegrationEnabled();
        TestTopology topology = TestTopology.unique();
        EnrichmentConfig config = new EnrichmentConfig();

        try (Connection connection = connectionFactory(config).newConnection("enrichment-publisher-integration-test");
                Channel channel = connection.createChannel()) {
            channel.exchangeDeclare(topology.exchange(), RabbitMqTopology.EVENTS_EXCHANGE_TYPE, true, false, false,
                    Collections.emptyMap());
            channel.queueDeclare(topology.retryDelayQueue(), true, false, false, Map.of(
                    "x-message-ttl", 1,
                    "x-dead-letter-exchange", topology.exchange(),
                    "x-dead-letter-routing-key", topology.retryReadyRoutingKey()));

            RabbitMqEnrichmentEventPublisher publisher = publisher(config, topology);
            try {
                InvoiceEventPublishingException exception =
                        assertThrows(InvoiceEventPublishingException.class, publisher::start);
                assertTrue(exception.getMessage().contains("startup failed"));
            } finally {
                publisher.close();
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

    private static RabbitMqEnrichmentEventPublisher publisher(EnrichmentConfig config, TestTopology topology) {
        return new RabbitMqEnrichmentEventPublisher(
                config,
                new InvoiceEventJsonCodec(),
                topology.exchange(),
                topology.retryDelayQueue(),
                topology.retryReadyQueue(),
                topology.enrichedRoutingKey(),
                topology.retryRoutingKey(),
                topology.failedRoutingKey(),
                topology.retryReadyRoutingKey(),
                TEST_RETRY_DELAY_MS);
    }

    private static GetResponse awaitMessage(Channel channel, String queueName) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            GetResponse response = channel.basicGet(queueName, true);
            if (response != null) {
                return response;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        throw new AssertionError("Timed out waiting for message from " + queueName);
    }

    private static void cleanup(Channel channel, TestTopology topology) throws Exception {
        deleteQueue(channel, topology.enrichedQueue());
        deleteQueue(channel, topology.failedQueue());
        deleteQueue(channel, topology.retryDelayQueue());
        deleteQueue(channel, topology.retryReadyQueue());
        try {
            channel.exchangeDelete(topology.exchange());
        } catch (Exception ignored) {
        }
    }

    private static void deleteQueue(Channel channel, String queueName) {
        try {
            channel.queueDelete(queueName);
        } catch (Exception ignored) {
        }
    }

    private static void assertProperties(
            AMQP.BasicProperties properties,
            String routingKey,
            InvoiceEvent event) {
        assertEquals(2, properties.getDeliveryMode());
        assertEquals("application/json", properties.getContentType());
        assertEquals("UTF-8", properties.getContentEncoding());
        assertEquals(event.getMessageId(), properties.getMessageId());
        assertEquals(routingKey, properties.getType());
        assertNotNull(properties.getTimestamp());
        assertEquals(event.getRetryCount(), properties.getHeaders().get("retry-count"));
    }

    private static InvoiceEvent event(InvoiceStatus status) {
        int retryCount = status == InvoiceStatus.RETRY || status == InvoiceStatus.FAILED ? 1 : 0;
        String reason = status == InvoiceStatus.RETRY || status == InvoiceStatus.FAILED ? "rate API unavailable" : null;
        return new InvoiceEvent(
                "message-" + UUID.randomUUID(),
                "2026-06-22T12:15:30Z",
                status,
                invoice(),
                List.of(),
                reason,
                retryCount);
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

    private record TestTopology(
            String exchange,
            String retryDelayQueue,
            String retryReadyQueue,
            String enrichedQueue,
            String failedQueue,
            String enrichedRoutingKey,
            String retryRoutingKey,
            String failedRoutingKey,
            String retryReadyRoutingKey) {
        private static TestTopology unique() {
            String suffix = UUID.randomUUID().toString();
            return new TestTopology(
                    "test.enrichment.publisher.events." + suffix,
                    "test.q.enrichment.retry.delay." + suffix,
                    "test.q.enrichment.retry.ready." + suffix,
                    "test.q.enrichment.enriched." + suffix,
                    "test.q.enrichment.failed." + suffix,
                    "test.invoices.enriched." + suffix,
                    "test.invoices.retry." + suffix,
                    "test.invoices.failed." + suffix,
                    "test.invoices.retry.ready." + suffix);
        }
    }
}
