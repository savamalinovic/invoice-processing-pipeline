package org.unibl.etf.invoice.restapi.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RestApiConfigTest {
    private static final String[] KEYS = {
            "http.host",
            "http.port",
            "http.base.path",
            "http.worker.threads",
            "http.shutdown.timeout.ms",
            "redis.host",
            "redis.port",
            "redis.database",
            "redis.connect.timeout.ms",
            "redis.socket.timeout.ms",
            "redis.pool.max.total",
            "redis.pool.max.idle",
            "redis.pool.min.idle",
            "redis.key.invoice.prefix",
            "redis.key.client.prefix",
            "redis.index.all",
            "redis.index.status.prefix",
            "redis.password",
            "stats.average.scale"
    };

    @BeforeEach
    @AfterEach
    void clearProperties() {
        for (String key : KEYS) {
            System.clearProperty(key);
        }
    }

    @Test
    void loadsDefaults() {
        RestApiConfig config = new RestApiConfig(name -> null);

        assertEquals("127.0.0.1", config.getHttpHost());
        assertEquals(8080, config.getHttpPort());
        assertEquals("/api/", config.getHttpBasePath());
        assertEquals(16, config.getHttpWorkerThreads());
        assertEquals(5000, config.getHttpShutdownTimeoutMs());
        assertEquals("127.0.0.1", config.getRedisHost());
        assertEquals(6379, config.getRedisPort());
        assertEquals(0, config.getRedisDatabase());
        assertEquals("invoice:", config.getRedisKeyInvoicePrefix());
        assertEquals("client:", config.getRedisKeyClientPrefix());
        assertEquals("invoices", config.getRedisIndexAll());
        assertEquals("invoices:status:", config.getRedisIndexStatusPrefix());
        assertEquals(2, config.getStatsAverageScale());
        assertFalse(config.getRedisPassword().isPresent());
    }

    @Test
    void systemPropertiesOverrideDefaultsAndPasswordUsesSystemPropertyFirst() {
        System.setProperty("http.host", "0.0.0.0");
        System.setProperty("http.port", "9090");
        System.setProperty("http.base.path", "//rest//api/");
        System.setProperty("redis.password", "secret");

        RestApiConfig config = new RestApiConfig(name -> "env-secret");

        assertEquals("0.0.0.0", config.getHttpHost());
        assertEquals(9090, config.getHttpPort());
        assertEquals("/rest/api/", config.getHttpBasePath());
        assertEquals("secret", config.getRedisPassword().orElseThrow());
        assertFalse(config.toString().contains("secret"));
    }

    @Test
    void redisPasswordCanComeFromEnvironment() {
        RestApiConfig config = new RestApiConfig(name -> "REDIS_PASSWORD".equals(name) ? "env-secret" : null);

        assertEquals("env-secret", config.getRedisPassword().orElseThrow());
        assertFalse(config.toString().contains("env-secret"));
    }

    @Test
    void rejectsInvalidHttpValues() {
        assertInvalid("http.host", " ");
        assertInvalid("http.port", "0");
        assertInvalid("http.port", "65536");
        assertInvalid("http.base.path", "api/");
        assertInvalid("http.base.path", "/api");
        assertInvalid("http.worker.threads", "0");
        assertInvalid("http.worker.threads", "513");
        assertInvalid("http.shutdown.timeout.ms", "0");
    }

    @Test
    void rejectsInvalidRedisValues() {
        assertInvalid("redis.host", " ");
        assertInvalid("redis.port", "0");
        assertInvalid("redis.port", "65536");
        assertInvalid("redis.database", "-1");
        assertInvalid("redis.connect.timeout.ms", "0");
        assertInvalid("redis.socket.timeout.ms", "0");
        assertInvalid("redis.pool.max.total", "0");
        assertInvalid("redis.pool.max.idle", "17");
        assertInvalid("redis.pool.min.idle", "9");
        assertInvalid("redis.key.invoice.prefix", " ");
        assertInvalid("redis.key.client.prefix", " ");
        assertInvalid("redis.index.all", " ");
        assertInvalid("redis.index.status.prefix", " ");
    }

    @Test
    void rejectsInvalidStatisticsScale() {
        assertInvalid("stats.average.scale", "-1");
        assertInvalid("stats.average.scale", "11");
    }

    @Test
    void testConstructorCanAllowPortZero() {
        Properties properties = defaults();
        properties.setProperty("http.port", "0");

        RestApiConfig config = RestApiConfig.forTesting(properties, name -> null);

        assertEquals(0, config.getHttpPort());
    }

    private static void assertInvalid(String key, String value) {
        System.setProperty(key, value);
        assertThrows(IllegalArgumentException.class, () -> new RestApiConfig(name -> null));
        System.clearProperty(key);
    }

    static Properties defaults() {
        Properties properties = new Properties();
        for (Map.Entry<String, String> entry : Map.ofEntries(
                Map.entry("http.host", "127.0.0.1"),
                Map.entry("http.port", "8080"),
                Map.entry("http.base.path", "/api/"),
                Map.entry("http.worker.threads", "4"),
                Map.entry("http.shutdown.timeout.ms", "5000"),
                Map.entry("redis.host", "127.0.0.1"),
                Map.entry("redis.port", "6379"),
                Map.entry("redis.database", "0"),
                Map.entry("redis.connect.timeout.ms", "2000"),
                Map.entry("redis.socket.timeout.ms", "2000"),
                Map.entry("redis.pool.max.total", "16"),
                Map.entry("redis.pool.max.idle", "8"),
                Map.entry("redis.pool.min.idle", "1"),
                Map.entry("redis.key.invoice.prefix", "invoice:"),
                Map.entry("redis.key.client.prefix", "client:"),
                Map.entry("redis.index.all", "invoices"),
                Map.entry("redis.index.status.prefix", "invoices:status:"),
                Map.entry("stats.average.scale", "2")).entrySet()) {
            properties.setProperty(entry.getKey(), entry.getValue());
        }
        return properties;
    }
}
