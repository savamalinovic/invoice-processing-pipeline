package org.unibl.etf.invoice.enrichment.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EnrichmentConfigTest {
    private static final String REDIS_PASSWORD_ENV_KEY = "REDIS_PASSWORD";
    private static final String RABBITMQ_PASSWORD_ENV_KEY = "RABBITMQ_PASSWORD";
    private static final String RABBITMQ_HOST_KEY = "rabbitmq.host";
    private static final String RABBITMQ_PORT_KEY = "rabbitmq.port";
    private static final String RABBITMQ_VIRTUAL_HOST_KEY = "rabbitmq.virtual.host";
    private static final String RABBITMQ_USERNAME_KEY = "rabbitmq.username";
    private static final String RABBITMQ_CONNECTION_TIMEOUT_MS_KEY = "rabbitmq.connection.timeout.ms";
    private static final String RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY = "rabbitmq.requested.heartbeat.seconds";
    private static final String RABBITMQ_CONSUMER_PREFETCH_KEY = "rabbitmq.consumer.prefetch";
    private static final String RABBITMQ_CONSUMER_COUNT_KEY = "rabbitmq.consumer.count";
    private static final String RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY = "rabbitmq.shutdown.timeout.ms";
    private static final String RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY =
            "rabbitmq.publisher.confirm.timeout.ms";
    private static final String RABBITMQ_RETRY_DELAY_MS_KEY = "rabbitmq.retry.delay.ms";
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private static final String ENRICHMENT_MAX_RETRY_COUNT_KEY = "enrichment.max.retry.count";
    private static final String ENRICHMENT_TOTAL_BAM_SCALE_KEY = "enrichment.total.bam.scale";
    private static final String EXCHANGE_RATE_API_URL_KEY = "exchange.rate.api.url";
    private static final String EXCHANGE_RATE_API_CONNECT_TIMEOUT_MS_KEY =
            "exchange.rate.api.connect.timeout.ms";
    private static final String EXCHANGE_RATE_API_REQUEST_TIMEOUT_MS_KEY =
            "exchange.rate.api.request.timeout.ms";
    private static final String EXCHANGE_RATE_CACHE_TTL_SECONDS_KEY = "exchange.rate.cache.ttl.seconds";
    private static final String EXCHANGE_RATE_CACHE_KEY_PREFIX_KEY = "exchange.rate.cache.key.prefix";
    private static final String EXCHANGE_RATE_CALCULATION_SCALE_KEY = "exchange.rate.calculation.scale";
    private static final String REDIS_HOST_KEY = "redis.host";
    private static final String REDIS_PORT_KEY = "redis.port";
    private static final String REDIS_DATABASE_KEY = "redis.database";
    private static final String REDIS_CONNECT_TIMEOUT_MS_KEY = "redis.connect.timeout.ms";
    private static final String REDIS_SOCKET_TIMEOUT_MS_KEY = "redis.socket.timeout.ms";
    private static final String REDIS_POOL_MAX_TOTAL_KEY = "redis.pool.max.total";
    private static final String REDIS_POOL_MAX_IDLE_KEY = "redis.pool.max.idle";
    private static final String REDIS_POOL_MIN_IDLE_KEY = "redis.pool.min.idle";
    private static final String REDIS_PASSWORD_KEY = "redis.password";
    private static final String[] MANAGED_SYSTEM_PROPERTIES = {
            RABBITMQ_HOST_KEY,
            RABBITMQ_PORT_KEY,
            RABBITMQ_VIRTUAL_HOST_KEY,
            RABBITMQ_USERNAME_KEY,
            RABBITMQ_CONNECTION_TIMEOUT_MS_KEY,
            RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY,
            RABBITMQ_CONSUMER_PREFETCH_KEY,
            RABBITMQ_CONSUMER_COUNT_KEY,
            RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY,
            RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY,
            RABBITMQ_RETRY_DELAY_MS_KEY,
            RABBITMQ_PASSWORD_KEY,
            ENRICHMENT_MAX_RETRY_COUNT_KEY,
            ENRICHMENT_TOTAL_BAM_SCALE_KEY,
            EXCHANGE_RATE_API_URL_KEY,
            EXCHANGE_RATE_API_CONNECT_TIMEOUT_MS_KEY,
            EXCHANGE_RATE_API_REQUEST_TIMEOUT_MS_KEY,
            EXCHANGE_RATE_CACHE_TTL_SECONDS_KEY,
            EXCHANGE_RATE_CACHE_KEY_PREFIX_KEY,
            EXCHANGE_RATE_CALCULATION_SCALE_KEY,
            REDIS_HOST_KEY,
            REDIS_PORT_KEY,
            REDIS_DATABASE_KEY,
            REDIS_CONNECT_TIMEOUT_MS_KEY,
            REDIS_SOCKET_TIMEOUT_MS_KEY,
            REDIS_POOL_MAX_TOTAL_KEY,
            REDIS_POOL_MAX_IDLE_KEY,
            REDIS_POOL_MIN_IDLE_KEY,
            REDIS_PASSWORD_KEY
    };

    private Map<String, String> previousProperties;

    @BeforeEach
    void saveSystemProperties() {
        previousProperties = new LinkedHashMap<>();
        for (String key : MANAGED_SYSTEM_PROPERTIES) {
            previousProperties.put(key, System.getProperty(key));
            System.clearProperty(key);
        }
    }

    @AfterEach
    void restoreSystemProperties() {
        for (Map.Entry<String, String> entry : previousProperties.entrySet()) {
            restoreSystemProperty(entry.getKey(), entry.getValue());
        }
    }

    @Test
    void loadsDefaultValues() {
        EnrichmentConfig config = configWithoutEnvironmentPassword();

        assertEquals("127.0.0.1", config.getRabbitMqHost());
        assertEquals(5672, config.getRabbitMqPort());
        assertEquals("/invoice-processing", config.getRabbitMqVirtualHost());
        assertEquals("invoice_app", config.getRabbitMqUsername());
        assertEquals(5000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(30, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(10, config.getRabbitMqConsumerPrefetch());
        assertEquals(4, config.getRabbitMqConsumerCount());
        assertEquals(5000, config.getRabbitMqShutdownTimeoutMs());
        assertEquals(5000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertEquals(10000, config.getRabbitMqRetryDelayMs());
        assertTrue(config.getRabbitMqPassword().isEmpty());
        assertEquals(3, config.getEnrichmentMaxRetryCount());
        assertEquals(2, config.getEnrichmentTotalBamScale());
        assertEquals(URI.create("https://open.er-api.com/v6/latest/BAM"), config.getExchangeRateApiUrl());
        assertEquals(3000, config.getExchangeRateApiConnectTimeoutMs());
        assertEquals(5000, config.getExchangeRateApiRequestTimeoutMs());
        assertEquals(3600, config.getExchangeRateCacheTtlSeconds());
        assertEquals("rate:", config.getExchangeRateCacheKeyPrefix());
        assertEquals(12, config.getExchangeRateCalculationScale());
        assertEquals("127.0.0.1", config.getRedisHost());
        assertEquals(6379, config.getRedisPort());
        assertEquals(0, config.getRedisDatabase());
        assertEquals(2000, config.getRedisConnectTimeoutMs());
        assertEquals(2000, config.getRedisSocketTimeoutMs());
        assertEquals(12, config.getRedisPoolMaxTotal());
        assertEquals(6, config.getRedisPoolMaxIdle());
        assertEquals(1, config.getRedisPoolMinIdle());
        assertTrue(config.getRedisPassword().isEmpty());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(RABBITMQ_HOST_KEY, "rabbit.local");
        System.setProperty(RABBITMQ_PORT_KEY, "5673");
        System.setProperty(RABBITMQ_VIRTUAL_HOST_KEY, "/test-vhost");
        System.setProperty(RABBITMQ_USERNAME_KEY, "enrichment");
        System.setProperty(RABBITMQ_CONNECTION_TIMEOUT_MS_KEY, "6000");
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, "45");
        System.setProperty(RABBITMQ_CONSUMER_PREFETCH_KEY, "7");
        System.setProperty(RABBITMQ_CONSUMER_COUNT_KEY, "2");
        System.setProperty(RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY, "3000");
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, "4000");
        System.setProperty(RABBITMQ_RETRY_DELAY_MS_KEY, "2500");
        System.setProperty(ENRICHMENT_MAX_RETRY_COUNT_KEY, "5");
        System.setProperty(ENRICHMENT_TOTAL_BAM_SCALE_KEY, "4");
        System.setProperty(EXCHANGE_RATE_API_URL_KEY, "https://rates.example.test/latest/BAM");
        System.setProperty(EXCHANGE_RATE_API_CONNECT_TIMEOUT_MS_KEY, "1000");
        System.setProperty(EXCHANGE_RATE_API_REQUEST_TIMEOUT_MS_KEY, "2000");
        System.setProperty(EXCHANGE_RATE_CACHE_TTL_SECONDS_KEY, "1800");
        System.setProperty(EXCHANGE_RATE_CACHE_KEY_PREFIX_KEY, "test-rate:");
        System.setProperty(EXCHANGE_RATE_CALCULATION_SCALE_KEY, "18");
        System.setProperty(REDIS_HOST_KEY, "redis.local");
        System.setProperty(REDIS_PORT_KEY, "6380");
        System.setProperty(REDIS_DATABASE_KEY, "2");
        System.setProperty(REDIS_CONNECT_TIMEOUT_MS_KEY, "1100");
        System.setProperty(REDIS_SOCKET_TIMEOUT_MS_KEY, "1200");
        System.setProperty(REDIS_POOL_MAX_TOTAL_KEY, "20");
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, "10");
        System.setProperty(REDIS_POOL_MIN_IDLE_KEY, "2");

        EnrichmentConfig config = configWithoutEnvironmentPassword();

        assertEquals("rabbit.local", config.getRabbitMqHost());
        assertEquals(5673, config.getRabbitMqPort());
        assertEquals("/test-vhost", config.getRabbitMqVirtualHost());
        assertEquals("enrichment", config.getRabbitMqUsername());
        assertEquals(6000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(45, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(7, config.getRabbitMqConsumerPrefetch());
        assertEquals(2, config.getRabbitMqConsumerCount());
        assertEquals(3000, config.getRabbitMqShutdownTimeoutMs());
        assertEquals(4000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertEquals(2500, config.getRabbitMqRetryDelayMs());
        assertEquals(5, config.getEnrichmentMaxRetryCount());
        assertEquals(4, config.getEnrichmentTotalBamScale());
        assertEquals(URI.create("https://rates.example.test/latest/BAM"), config.getExchangeRateApiUrl());
        assertEquals(1000, config.getExchangeRateApiConnectTimeoutMs());
        assertEquals(2000, config.getExchangeRateApiRequestTimeoutMs());
        assertEquals(1800, config.getExchangeRateCacheTtlSeconds());
        assertEquals("test-rate:", config.getExchangeRateCacheKeyPrefix());
        assertEquals(18, config.getExchangeRateCalculationScale());
        assertEquals("redis.local", config.getRedisHost());
        assertEquals(6380, config.getRedisPort());
        assertEquals(2, config.getRedisDatabase());
        assertEquals(1100, config.getRedisConnectTimeoutMs());
        assertEquals(1200, config.getRedisSocketTimeoutMs());
        assertEquals(20, config.getRedisPoolMaxTotal());
        assertEquals(10, config.getRedisPoolMaxIdle());
        assertEquals(2, config.getRedisPoolMinIdle());
    }

    @Test
    void redisPasswordComesFromSystemPropertyWhenPresent() {
        System.setProperty(REDIS_PASSWORD_KEY, "redis-system-secret");

        EnrichmentConfig config = new EnrichmentConfig(environmentPassword("redis-environment-secret"));

        assertEquals("redis-system-secret", config.getRedisPassword().orElseThrow());
    }

    @Test
    void redisPasswordFallsBackToEnvironmentProvider() {
        EnrichmentConfig config = new EnrichmentConfig(environmentPassword("redis-environment-secret"));

        assertEquals("redis-environment-secret", config.getRedisPassword().orElseThrow());
    }

    @Test
    void redisPasswordIsNotIncludedInToString() {
        System.setProperty(REDIS_PASSWORD_KEY, "redis-secret");

        String text = configWithoutEnvironmentPassword().toString();

        assertFalse(text.contains("redis-secret"));
        assertTrue(text.contains("redisPasswordPresent=true"));
    }

    @Test
    void rabbitMqPasswordComesFromSystemPropertyWhenPresent() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-system-secret");

        EnrichmentConfig config = new EnrichmentConfig(environmentPassword("rabbit-environment-secret"));

        assertEquals("rabbit-system-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void rabbitMqPasswordFallsBackToEnvironmentProvider() {
        EnrichmentConfig config = new EnrichmentConfig(environmentPassword("rabbit-environment-secret"));

        assertEquals("rabbit-environment-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void rabbitMqPasswordIsNotIncludedInToString() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-secret");

        String text = configWithoutEnvironmentPassword().toString();

        assertFalse(text.contains("rabbit-secret"));
        assertTrue(text.contains("rabbitMqPasswordPresent=true"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://rates.example.test/latest/BAM", "/latest/BAM", "https:/latest/BAM", "not a uri"})
    void invalidExchangeRateApiUrlsAreRejected(String url) {
        System.setProperty(EXCHANGE_RATE_API_URL_KEY, url);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidExchangeRateApiConnectTimeoutsAreRejected(String timeout) {
        System.setProperty(EXCHANGE_RATE_API_CONNECT_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidExchangeRateApiRequestTimeoutsAreRejected(String timeout) {
        System.setProperty(EXCHANGE_RATE_API_REQUEST_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "3601", "not-a-number"})
    void invalidExchangeRateCacheTtlsAreRejected(String ttl) {
        System.setProperty(EXCHANGE_RATE_CACHE_TTL_SECONDS_KEY, ttl);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankExchangeRateCachePrefixIsRejected() {
        System.setProperty(EXCHANGE_RATE_CACHE_KEY_PREFIX_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"5", "19", "not-a-number"})
    void invalidExchangeRateCalculationScalesAreRejected(String scale) {
        System.setProperty(EXCHANGE_RATE_CALCULATION_SCALE_KEY, scale);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRabbitMqHostIsRejected() {
        System.setProperty(RABBITMQ_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidRabbitMqPortsAreRejected(String port) {
        System.setProperty(RABBITMQ_PORT_KEY, port);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankVirtualHostIsRejected() {
        System.setProperty(RABBITMQ_VIRTUAL_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankUsernameIsRejected() {
        System.setProperty(RABBITMQ_USERNAME_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidConnectionTimeoutsAreRejected(String timeout) {
        System.setProperty(RABBITMQ_CONNECTION_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidHeartbeatsAreRejected(String heartbeat) {
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, heartbeat);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidPrefetchValuesAreRejected(String prefetch) {
        System.setProperty(RABBITMQ_CONSUMER_PREFETCH_KEY, prefetch);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidConsumerCountsAreRejected(String consumerCount) {
        System.setProperty(RABBITMQ_CONSUMER_COUNT_KEY, consumerCount);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidShutdownTimeoutsAreRejected(String shutdownTimeout) {
        System.setProperty(RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY, shutdownTimeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidPublisherConfirmationTimeoutsAreRejected(String timeout) {
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "2147483648", "not-a-number"})
    void invalidRetryDelaysAreRejected(String retryDelay) {
        System.setProperty(RABBITMQ_RETRY_DELAY_MS_KEY, retryDelay);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-1", "not-a-number"})
    void invalidEnrichmentMaxRetryCountsAreRejected(String retryCount) {
        System.setProperty(ENRICHMENT_MAX_RETRY_COUNT_KEY, retryCount);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "7", "not-a-number"})
    void invalidTotalBamScalesAreRejected(String scale) {
        System.setProperty(ENRICHMENT_TOTAL_BAM_SCALE_KEY, scale);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRedisHostIsRejected() {
        System.setProperty(REDIS_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidRedisPortsAreRejected(String port) {
        System.setProperty(REDIS_PORT_KEY, port);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRedisDatabasesAreRejected(String database) {
        System.setProperty(REDIS_DATABASE_KEY, database);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRedisConnectTimeoutsAreRejected(String timeout) {
        System.setProperty(REDIS_CONNECT_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRedisSocketTimeoutsAreRejected(String timeout) {
        System.setProperty(REDIS_SOCKET_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRedisPoolMaxTotalsAreRejected(String maxTotal) {
        System.setProperty(REDIS_POOL_MAX_TOTAL_KEY, maxTotal);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRedisPoolMaxIdlesAreRejected(String maxIdle) {
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, maxIdle);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void redisPoolMaxIdleGreaterThanMaxTotalIsRejected() {
        System.setProperty(REDIS_POOL_MAX_TOTAL_KEY, "4");
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, "5");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRedisPoolMinIdlesAreRejected(String minIdle) {
        System.setProperty(REDIS_POOL_MIN_IDLE_KEY, minIdle);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void redisPoolMinIdleGreaterThanMaxIdleIsRejected() {
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, "2");
        System.setProperty(REDIS_POOL_MIN_IDLE_KEY, "3");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    private EnrichmentConfig configWithoutEnvironmentPassword() {
        return new EnrichmentConfig(key -> null);
    }

    private static Function<String, String> environmentPassword(String password) {
        return key -> RABBITMQ_PASSWORD_ENV_KEY.equals(key) || REDIS_PASSWORD_ENV_KEY.equals(key) ? password : null;
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
