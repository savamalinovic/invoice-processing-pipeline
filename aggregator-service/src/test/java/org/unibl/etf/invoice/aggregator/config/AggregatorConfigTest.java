package org.unibl.etf.invoice.aggregator.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AggregatorConfigTest {
    private static final String REDIS_HOST_KEY = "redis.host";
    private static final String REDIS_PORT_KEY = "redis.port";
    private static final String REDIS_PASSWORD_KEY = "redis.password";
    private static final String REDIS_TRANSACTION_MAX_RETRIES_KEY = "redis.transaction.max.retries";
    private static final String RABBITMQ_HOST_KEY = "rabbitmq.host";
    private static final String RABBITMQ_PORT_KEY = "rabbitmq.port";
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private static final String RABBITMQ_CONSUMER_PREFETCH_KEY = "rabbitmq.consumer.prefetch";

    @AfterEach
    void clearProperties() {
        System.clearProperty(REDIS_HOST_KEY);
        System.clearProperty(REDIS_PORT_KEY);
        System.clearProperty(REDIS_PASSWORD_KEY);
        System.clearProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY);
        System.clearProperty(RABBITMQ_HOST_KEY);
        System.clearProperty(RABBITMQ_PORT_KEY);
        System.clearProperty(RABBITMQ_PASSWORD_KEY);
        System.clearProperty(RABBITMQ_CONSUMER_PREFETCH_KEY);
    }

    @Test
    void loadsDefaultProperties() {
        AggregatorConfig config = new AggregatorConfig(name -> null);

        assertEquals("127.0.0.1", config.getRedisHost());
        assertEquals(6379, config.getRedisPort());
        assertEquals(0, config.getRedisDatabase());
        assertEquals("invoice:", config.getRedisKeyInvoicePrefix());
        assertEquals("invoice:event:", config.getRedisKeyEventPrefix());
        assertEquals("invoices", config.getRedisIndexAll());
        assertEquals("invoices:status:", config.getRedisIndexStatusPrefix());
        assertEquals(20, config.getRedisTransactionMaxRetries());
        assertFalse(config.getRedisPassword().isPresent());
        assertEquals("127.0.0.1", config.getRabbitMqHost());
        assertEquals(5672, config.getRabbitMqPort());
        assertEquals("/invoice-processing", config.getRabbitMqVirtualHost());
        assertEquals("invoice_app", config.getRabbitMqUsername());
        assertEquals(5000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(30, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(20, config.getRabbitMqConsumerPrefetch());
        assertEquals(4, config.getRabbitMqConsumerCount());
        assertEquals(5000, config.getRabbitMqShutdownTimeoutMs());
        assertFalse(config.getRabbitMqPassword().isPresent());
    }

    @Test
    void systemPropertiesOverrideFileValues() {
        System.setProperty(REDIS_HOST_KEY, "redis.example.test");
        System.setProperty(REDIS_PORT_KEY, "6380");
        System.setProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY, "5");
        System.setProperty(RABBITMQ_HOST_KEY, "rabbit.example.test");
        System.setProperty(RABBITMQ_PORT_KEY, "5673");
        System.setProperty(RABBITMQ_CONSUMER_PREFETCH_KEY, "7");

        AggregatorConfig config = new AggregatorConfig(name -> null);

        assertEquals("redis.example.test", config.getRedisHost());
        assertEquals(6380, config.getRedisPort());
        assertEquals(5, config.getRedisTransactionMaxRetries());
        assertEquals("rabbit.example.test", config.getRabbitMqHost());
        assertEquals(5673, config.getRabbitMqPort());
        assertEquals(7, config.getRabbitMqConsumerPrefetch());
    }

    @Test
    void passwordComesFromSystemPropertyBeforeEnvironmentAndIsMasked() {
        System.setProperty(REDIS_PASSWORD_KEY, "system-secret");

        AggregatorConfig config = new AggregatorConfig(Map.of("REDIS_PASSWORD", "env-secret")::get);

        assertEquals("system-secret", config.getRedisPassword().orElseThrow());
        assertFalse(config.toString().contains("system-secret"));
        assertFalse(config.toString().contains("env-secret"));
        assertTrue(config.toString().contains("redisPasswordPresent=true"));
    }

    @Test
    void passwordFallsBackToEnvironment() {
        AggregatorConfig config = new AggregatorConfig(Map.of("REDIS_PASSWORD", "env-secret")::get);

        assertEquals("env-secret", config.getRedisPassword().orElseThrow());
        assertFalse(config.toString().contains("env-secret"));
    }

    @Test
    void rabbitMqPasswordComesFromSystemPropertyBeforeEnvironmentAndIsMasked() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-system-secret");

        AggregatorConfig config = new AggregatorConfig(Map.of("RABBITMQ_PASSWORD", "rabbit-env-secret")::get);

        assertEquals("rabbit-system-secret", config.getRabbitMqPassword().orElseThrow());
        assertFalse(config.toString().contains("rabbit-system-secret"));
        assertFalse(config.toString().contains("rabbit-env-secret"));
        assertTrue(config.toString().contains("rabbitMqPasswordPresent=true"));
    }

    @Test
    void rabbitMqPasswordFallsBackToEnvironment() {
        AggregatorConfig config = new AggregatorConfig(Map.of("RABBITMQ_PASSWORD", "rabbit-env-secret")::get);

        assertEquals("rabbit-env-secret", config.getRabbitMqPassword().orElseThrow());
        assertFalse(config.toString().contains("rabbit-env-secret"));
    }

    @Test
    void invalidPortAndRetryCountAreRejected() {
        System.setProperty(REDIS_PORT_KEY, "70000");
        assertThrows(IllegalArgumentException.class, () -> new AggregatorConfig(name -> null));

        System.clearProperty(REDIS_PORT_KEY);
        System.setProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY, "0");
        assertThrows(IllegalArgumentException.class, () -> new AggregatorConfig(name -> null));

        System.clearProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY);
        System.setProperty(RABBITMQ_PORT_KEY, "0");
        assertThrows(IllegalArgumentException.class, () -> new AggregatorConfig(name -> null));

        System.clearProperty(RABBITMQ_PORT_KEY);
        System.setProperty(RABBITMQ_CONSUMER_PREFETCH_KEY, "0");
        assertThrows(IllegalArgumentException.class, () -> new AggregatorConfig(name -> null));
    }
}
