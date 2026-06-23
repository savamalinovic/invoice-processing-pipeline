package org.unibl.etf.invoice.enrichment.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

public class EnrichmentConfig {
    private static final String CONFIG_RESOURCE = "enrichment.properties";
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

    private final String rabbitMqHost;
    private final int rabbitMqPort;
    private final String rabbitMqVirtualHost;
    private final String rabbitMqUsername;
    private final int rabbitMqConnectionTimeoutMs;
    private final int rabbitMqRequestedHeartbeatSeconds;
    private final int rabbitMqConsumerPrefetch;
    private final int rabbitMqConsumerCount;
    private final int rabbitMqShutdownTimeoutMs;
    private final int rabbitMqPublisherConfirmTimeoutMs;
    private final int rabbitMqRetryDelayMs;
    private final Optional<String> rabbitMqPassword;
    private final int enrichmentMaxRetryCount;
    private final int enrichmentTotalBamScale;
    private final URI exchangeRateApiUrl;
    private final int exchangeRateApiConnectTimeoutMs;
    private final int exchangeRateApiRequestTimeoutMs;
    private final int exchangeRateCacheTtlSeconds;
    private final String exchangeRateCacheKeyPrefix;
    private final int exchangeRateCalculationScale;
    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int redisConnectTimeoutMs;
    private final int redisSocketTimeoutMs;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final Optional<String> redisPassword;

    public EnrichmentConfig() {
        this(System::getenv);
    }

    EnrichmentConfig(Function<String, String> environment) {
        if (environment == null) {
            throw new IllegalArgumentException("environment must not be null");
        }

        Properties properties = loadProperties();
        this.rabbitMqHost = requireNotBlank(valueFor(properties, RABBITMQ_HOST_KEY), RABBITMQ_HOST_KEY);
        this.rabbitMqPort = parsePort(valueFor(properties, RABBITMQ_PORT_KEY), RABBITMQ_PORT_KEY);
        this.rabbitMqVirtualHost = requireNotBlank(
                valueFor(properties, RABBITMQ_VIRTUAL_HOST_KEY),
                RABBITMQ_VIRTUAL_HOST_KEY);
        this.rabbitMqUsername = requireNotBlank(valueFor(properties, RABBITMQ_USERNAME_KEY), RABBITMQ_USERNAME_KEY);
        this.rabbitMqConnectionTimeoutMs = parsePositiveInt(
                valueFor(properties, RABBITMQ_CONNECTION_TIMEOUT_MS_KEY),
                RABBITMQ_CONNECTION_TIMEOUT_MS_KEY);
        this.rabbitMqRequestedHeartbeatSeconds = parseZeroOrPositiveInt(
                valueFor(properties, RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY),
                RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY);
        this.rabbitMqConsumerPrefetch = parsePositiveInt(
                valueFor(properties, RABBITMQ_CONSUMER_PREFETCH_KEY),
                RABBITMQ_CONSUMER_PREFETCH_KEY);
        this.rabbitMqConsumerCount = parsePositiveInt(
                valueFor(properties, RABBITMQ_CONSUMER_COUNT_KEY),
                RABBITMQ_CONSUMER_COUNT_KEY);
        this.rabbitMqShutdownTimeoutMs = parsePositiveInt(
                valueFor(properties, RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY),
                RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY);
        this.rabbitMqPublisherConfirmTimeoutMs = parsePositiveInt(
                valueFor(properties, RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY),
                RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY);
        this.rabbitMqRetryDelayMs = parseRangeInt(
                valueFor(properties, RABBITMQ_RETRY_DELAY_MS_KEY),
                RABBITMQ_RETRY_DELAY_MS_KEY,
                1,
                Integer.MAX_VALUE);
        this.rabbitMqPassword = loadRabbitMqPassword(environment);
        this.enrichmentMaxRetryCount = parseRangeInt(
                valueFor(properties, ENRICHMENT_MAX_RETRY_COUNT_KEY),
                ENRICHMENT_MAX_RETRY_COUNT_KEY,
                1,
                100);
        this.enrichmentTotalBamScale = parseRangeInt(
                valueFor(properties, ENRICHMENT_TOTAL_BAM_SCALE_KEY),
                ENRICHMENT_TOTAL_BAM_SCALE_KEY,
                0,
                6);
        this.exchangeRateApiUrl = parseHttpsUri(valueFor(properties, EXCHANGE_RATE_API_URL_KEY),
                EXCHANGE_RATE_API_URL_KEY);
        this.exchangeRateApiConnectTimeoutMs = parsePositiveInt(
                valueFor(properties, EXCHANGE_RATE_API_CONNECT_TIMEOUT_MS_KEY),
                EXCHANGE_RATE_API_CONNECT_TIMEOUT_MS_KEY);
        this.exchangeRateApiRequestTimeoutMs = parsePositiveInt(
                valueFor(properties, EXCHANGE_RATE_API_REQUEST_TIMEOUT_MS_KEY),
                EXCHANGE_RATE_API_REQUEST_TIMEOUT_MS_KEY);
        this.exchangeRateCacheTtlSeconds = parseRangeInt(
                valueFor(properties, EXCHANGE_RATE_CACHE_TTL_SECONDS_KEY),
                EXCHANGE_RATE_CACHE_TTL_SECONDS_KEY,
                1,
                3600);
        this.exchangeRateCacheKeyPrefix = requireNotBlank(
                valueFor(properties, EXCHANGE_RATE_CACHE_KEY_PREFIX_KEY),
                EXCHANGE_RATE_CACHE_KEY_PREFIX_KEY);
        this.exchangeRateCalculationScale = parseRangeInt(
                valueFor(properties, EXCHANGE_RATE_CALCULATION_SCALE_KEY),
                EXCHANGE_RATE_CALCULATION_SCALE_KEY,
                6,
                18);
        this.redisHost = requireNotBlank(valueFor(properties, REDIS_HOST_KEY), REDIS_HOST_KEY);
        this.redisPort = parsePort(valueFor(properties, REDIS_PORT_KEY), REDIS_PORT_KEY);
        this.redisDatabase = parseZeroOrPositiveInt(valueFor(properties, REDIS_DATABASE_KEY), REDIS_DATABASE_KEY);
        this.redisConnectTimeoutMs = parsePositiveInt(
                valueFor(properties, REDIS_CONNECT_TIMEOUT_MS_KEY),
                REDIS_CONNECT_TIMEOUT_MS_KEY);
        this.redisSocketTimeoutMs = parsePositiveInt(
                valueFor(properties, REDIS_SOCKET_TIMEOUT_MS_KEY),
                REDIS_SOCKET_TIMEOUT_MS_KEY);
        this.redisPoolMaxTotal = parsePositiveInt(
                valueFor(properties, REDIS_POOL_MAX_TOTAL_KEY),
                REDIS_POOL_MAX_TOTAL_KEY);
        this.redisPoolMaxIdle = parseZeroOrPositiveInt(
                valueFor(properties, REDIS_POOL_MAX_IDLE_KEY),
                REDIS_POOL_MAX_IDLE_KEY);
        if (redisPoolMaxIdle > redisPoolMaxTotal) {
            throw new IllegalArgumentException(REDIS_POOL_MAX_IDLE_KEY
                    + " must be less than or equal to "
                    + REDIS_POOL_MAX_TOTAL_KEY);
        }
        this.redisPoolMinIdle = parseZeroOrPositiveInt(
                valueFor(properties, REDIS_POOL_MIN_IDLE_KEY),
                REDIS_POOL_MIN_IDLE_KEY);
        if (redisPoolMinIdle > redisPoolMaxIdle) {
            throw new IllegalArgumentException(REDIS_POOL_MIN_IDLE_KEY
                    + " must be less than or equal to "
                    + REDIS_POOL_MAX_IDLE_KEY);
        }
        this.redisPassword = loadRedisPassword(environment);
    }

    public String getRabbitMqHost() {
        return rabbitMqHost;
    }

    public int getRabbitMqPort() {
        return rabbitMqPort;
    }

    public String getRabbitMqVirtualHost() {
        return rabbitMqVirtualHost;
    }

    public String getRabbitMqUsername() {
        return rabbitMqUsername;
    }

    public int getRabbitMqConnectionTimeoutMs() {
        return rabbitMqConnectionTimeoutMs;
    }

    public int getRabbitMqRequestedHeartbeatSeconds() {
        return rabbitMqRequestedHeartbeatSeconds;
    }

    public int getRabbitMqConsumerPrefetch() {
        return rabbitMqConsumerPrefetch;
    }

    public int getRabbitMqConsumerCount() {
        return rabbitMqConsumerCount;
    }

    public int getRabbitMqShutdownTimeoutMs() {
        return rabbitMqShutdownTimeoutMs;
    }

    public int getRabbitMqPublisherConfirmTimeoutMs() {
        return rabbitMqPublisherConfirmTimeoutMs;
    }

    public int getRabbitMqRetryDelayMs() {
        return rabbitMqRetryDelayMs;
    }

    public Optional<String> getRabbitMqPassword() {
        return rabbitMqPassword;
    }

    public int getEnrichmentMaxRetryCount() {
        return enrichmentMaxRetryCount;
    }

    public int getEnrichmentTotalBamScale() {
        return enrichmentTotalBamScale;
    }

    public URI getExchangeRateApiUrl() {
        return exchangeRateApiUrl;
    }

    public int getExchangeRateApiConnectTimeoutMs() {
        return exchangeRateApiConnectTimeoutMs;
    }

    public int getExchangeRateApiRequestTimeoutMs() {
        return exchangeRateApiRequestTimeoutMs;
    }

    public int getExchangeRateCacheTtlSeconds() {
        return exchangeRateCacheTtlSeconds;
    }

    public String getExchangeRateCacheKeyPrefix() {
        return exchangeRateCacheKeyPrefix;
    }

    public int getExchangeRateCalculationScale() {
        return exchangeRateCalculationScale;
    }

    public String getRedisHost() {
        return redisHost;
    }

    public int getRedisPort() {
        return redisPort;
    }

    public int getRedisDatabase() {
        return redisDatabase;
    }

    public int getRedisConnectTimeoutMs() {
        return redisConnectTimeoutMs;
    }

    public int getRedisSocketTimeoutMs() {
        return redisSocketTimeoutMs;
    }

    public int getRedisPoolMaxTotal() {
        return redisPoolMaxTotal;
    }

    public int getRedisPoolMaxIdle() {
        return redisPoolMaxIdle;
    }

    public int getRedisPoolMinIdle() {
        return redisPoolMinIdle;
    }

    public Optional<String> getRedisPassword() {
        return redisPassword;
    }

    @Override
    public String toString() {
        return "EnrichmentConfig{"
                + "rabbitMqHost='" + rabbitMqHost + '\''
                + ", rabbitMqPort=" + rabbitMqPort
                + ", rabbitMqVirtualHost='" + rabbitMqVirtualHost + '\''
                + ", rabbitMqUsername='" + rabbitMqUsername + '\''
                + ", rabbitMqConnectionTimeoutMs=" + rabbitMqConnectionTimeoutMs
                + ", rabbitMqRequestedHeartbeatSeconds=" + rabbitMqRequestedHeartbeatSeconds
                + ", rabbitMqConsumerPrefetch=" + rabbitMqConsumerPrefetch
                + ", rabbitMqConsumerCount=" + rabbitMqConsumerCount
                + ", rabbitMqShutdownTimeoutMs=" + rabbitMqShutdownTimeoutMs
                + ", rabbitMqPublisherConfirmTimeoutMs=" + rabbitMqPublisherConfirmTimeoutMs
                + ", rabbitMqRetryDelayMs=" + rabbitMqRetryDelayMs
                + ", rabbitMqPasswordPresent=" + rabbitMqPassword.isPresent()
                + ", enrichmentMaxRetryCount=" + enrichmentMaxRetryCount
                + ", enrichmentTotalBamScale=" + enrichmentTotalBamScale
                + ", exchangeRateApiUrl=" + exchangeRateApiUrl
                + ", exchangeRateApiConnectTimeoutMs=" + exchangeRateApiConnectTimeoutMs
                + ", exchangeRateApiRequestTimeoutMs=" + exchangeRateApiRequestTimeoutMs
                + ", exchangeRateCacheTtlSeconds=" + exchangeRateCacheTtlSeconds
                + ", exchangeRateCacheKeyPrefix='" + exchangeRateCacheKeyPrefix + '\''
                + ", exchangeRateCalculationScale=" + exchangeRateCalculationScale
                + ", redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", redisConnectTimeoutMs=" + redisConnectTimeoutMs
                + ", redisSocketTimeoutMs=" + redisSocketTimeoutMs
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", redisPasswordPresent=" + redisPassword.isPresent()
                + '}';
    }

    private static Properties loadProperties() {
        Properties properties = new Properties();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();

        try (InputStream input = classLoader.getResourceAsStream(CONFIG_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("Cannot load " + CONFIG_RESOURCE + " from the classpath");
            }
            properties.load(input);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load " + CONFIG_RESOURCE + " from the classpath", e);
        }

        return properties;
    }

    private static String valueFor(Properties properties, String key) {
        String systemValue = System.getProperty(key);
        return systemValue != null ? systemValue : properties.getProperty(key);
    }

    private static int parsePort(String value, String key) {
        String portText = requireNotBlank(value, key);
        int port;

        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }

        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(key + " must be between 1 and 65535");
        }

        return port;
    }

    private static int parsePositiveInt(String value, String key) {
        String text = requireNotBlank(value, key);
        int parsed;

        try {
            parsed = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }

        if (parsed <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }

        return parsed;
    }

    private static int parseZeroOrPositiveInt(String value, String key) {
        String text = requireNotBlank(value, key);
        int parsed;

        try {
            parsed = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }

        if (parsed < 0) {
            throw new IllegalArgumentException(key + " must be zero or greater");
        }

        return parsed;
    }

    private static int parseRangeInt(String value, String key, int minInclusive, int maxInclusive) {
        String text = requireNotBlank(value, key);
        int parsed;

        try {
            parsed = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }

        if (parsed < minInclusive || parsed > maxInclusive) {
            throw new IllegalArgumentException(key
                    + " must be between "
                    + minInclusive
                    + " and "
                    + maxInclusive);
        }

        return parsed;
    }

    private static URI parseHttpsUri(String value, String key) {
        String text = requireNotBlank(value, key);
        URI uri;

        try {
            uri = new URI(text);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(key + " must be a valid URI", e);
        }

        if (!uri.isAbsolute() || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new IllegalArgumentException(key + " must be an absolute HTTPS URI");
        }

        return uri;
    }

    private static Optional<String> loadRedisPassword(Function<String, String> environment) {
        String systemPassword = System.getProperty(REDIS_PASSWORD_KEY);
        if (systemPassword != null && !systemPassword.isBlank()) {
            return Optional.of(systemPassword);
        }

        String environmentPassword = environment.apply(REDIS_PASSWORD_ENV_KEY);
        if (environmentPassword != null && !environmentPassword.isBlank()) {
            return Optional.of(environmentPassword);
        }

        return Optional.empty();
    }

    private static Optional<String> loadRabbitMqPassword(Function<String, String> environment) {
        String systemPassword = System.getProperty(RABBITMQ_PASSWORD_KEY);
        if (systemPassword != null && !systemPassword.isBlank()) {
            return Optional.of(systemPassword);
        }

        String environmentPassword = environment.apply(RABBITMQ_PASSWORD_ENV_KEY);
        if (environmentPassword != null && !environmentPassword.isBlank()) {
            return Optional.of(environmentPassword);
        }

        return Optional.empty();
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
    }
}
