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

    @AfterEach
    void clearProperties() {
        System.clearProperty(REDIS_HOST_KEY);
        System.clearProperty(REDIS_PORT_KEY);
        System.clearProperty(REDIS_PASSWORD_KEY);
        System.clearProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY);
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
    }

    @Test
    void systemPropertiesOverrideFileValues() {
        System.setProperty(REDIS_HOST_KEY, "redis.example.test");
        System.setProperty(REDIS_PORT_KEY, "6380");
        System.setProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY, "5");

        AggregatorConfig config = new AggregatorConfig(name -> null);

        assertEquals("redis.example.test", config.getRedisHost());
        assertEquals(6380, config.getRedisPort());
        assertEquals(5, config.getRedisTransactionMaxRetries());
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
    void invalidPortAndRetryCountAreRejected() {
        System.setProperty(REDIS_PORT_KEY, "70000");
        assertThrows(IllegalArgumentException.class, () -> new AggregatorConfig(name -> null));

        System.clearProperty(REDIS_PORT_KEY);
        System.setProperty(REDIS_TRANSACTION_MAX_RETRIES_KEY, "0");
        assertThrows(IllegalArgumentException.class, () -> new AggregatorConfig(name -> null));
    }
}
