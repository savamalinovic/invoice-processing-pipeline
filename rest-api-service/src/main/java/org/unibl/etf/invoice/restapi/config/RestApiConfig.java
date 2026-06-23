package org.unibl.etf.invoice.restapi.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

public final class RestApiConfig {
    private static final String CONFIG_RESOURCE = "rest-api.properties";
    private static final String REDIS_PASSWORD_ENV_KEY = "REDIS_PASSWORD";
    private static final int MAX_WORKER_THREADS = 512;

    private static final String HTTP_HOST_KEY = "http.host";
    private static final String HTTP_PORT_KEY = "http.port";
    private static final String HTTP_BASE_PATH_KEY = "http.base.path";
    private static final String HTTP_WORKER_THREADS_KEY = "http.worker.threads";
    private static final String HTTP_SHUTDOWN_TIMEOUT_MS_KEY = "http.shutdown.timeout.ms";
    private static final String REDIS_HOST_KEY = "redis.host";
    private static final String REDIS_PORT_KEY = "redis.port";
    private static final String REDIS_DATABASE_KEY = "redis.database";
    private static final String REDIS_CONNECT_TIMEOUT_MS_KEY = "redis.connect.timeout.ms";
    private static final String REDIS_SOCKET_TIMEOUT_MS_KEY = "redis.socket.timeout.ms";
    private static final String REDIS_POOL_MAX_TOTAL_KEY = "redis.pool.max.total";
    private static final String REDIS_POOL_MAX_IDLE_KEY = "redis.pool.max.idle";
    private static final String REDIS_POOL_MIN_IDLE_KEY = "redis.pool.min.idle";
    private static final String REDIS_KEY_INVOICE_PREFIX_KEY = "redis.key.invoice.prefix";
    private static final String REDIS_KEY_CLIENT_PREFIX_KEY = "redis.key.client.prefix";
    private static final String REDIS_INDEX_ALL_KEY = "redis.index.all";
    private static final String REDIS_INDEX_STATUS_PREFIX_KEY = "redis.index.status.prefix";
    private static final String REDIS_PASSWORD_KEY = "redis.password";
    private static final String STATS_AVERAGE_SCALE_KEY = "stats.average.scale";

    private final String httpHost;
    private final int httpPort;
    private final String httpBasePath;
    private final int httpWorkerThreads;
    private final int httpShutdownTimeoutMs;
    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int redisConnectTimeoutMs;
    private final int redisSocketTimeoutMs;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final String redisKeyInvoicePrefix;
    private final String redisKeyClientPrefix;
    private final String redisIndexAll;
    private final String redisIndexStatusPrefix;
    private final int statsAverageScale;
    private final Optional<String> redisPassword;

    public RestApiConfig() {
        this(System::getenv);
    }

    RestApiConfig(Function<String, String> environment) {
        this(loadProperties(), environment, false);
    }

    public static RestApiConfig forTesting(Properties properties, Function<String, String> environment) {
        return new RestApiConfig(properties, environment, true);
    }

    RestApiConfig(Properties properties, Function<String, String> environment, boolean allowPortZero) {
        Objects.requireNonNull(properties, "properties must not be null");
        Objects.requireNonNull(environment, "environment must not be null");

        this.httpHost = requireNotBlank(valueFor(properties, HTTP_HOST_KEY), HTTP_HOST_KEY);
        this.httpPort = parsePort(valueFor(properties, HTTP_PORT_KEY), HTTP_PORT_KEY, allowPortZero);
        this.httpBasePath = normalizeBasePath(valueFor(properties, HTTP_BASE_PATH_KEY));
        this.httpWorkerThreads = parseRangeInt(
                valueFor(properties, HTTP_WORKER_THREADS_KEY),
                HTTP_WORKER_THREADS_KEY,
                1,
                MAX_WORKER_THREADS);
        this.httpShutdownTimeoutMs = parsePositiveInt(
                valueFor(properties, HTTP_SHUTDOWN_TIMEOUT_MS_KEY),
                HTTP_SHUTDOWN_TIMEOUT_MS_KEY);
        this.redisHost = requireNotBlank(valueFor(properties, REDIS_HOST_KEY), REDIS_HOST_KEY);
        this.redisPort = parsePort(valueFor(properties, REDIS_PORT_KEY), REDIS_PORT_KEY, false);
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
        this.redisKeyInvoicePrefix = requireNotBlank(
                valueFor(properties, REDIS_KEY_INVOICE_PREFIX_KEY),
                REDIS_KEY_INVOICE_PREFIX_KEY);
        this.redisKeyClientPrefix = requireNotBlank(
                valueFor(properties, REDIS_KEY_CLIENT_PREFIX_KEY),
                REDIS_KEY_CLIENT_PREFIX_KEY);
        this.redisIndexAll = requireNotBlank(valueFor(properties, REDIS_INDEX_ALL_KEY), REDIS_INDEX_ALL_KEY);
        this.redisIndexStatusPrefix = requireNotBlank(
                valueFor(properties, REDIS_INDEX_STATUS_PREFIX_KEY),
                REDIS_INDEX_STATUS_PREFIX_KEY);
        this.statsAverageScale = parseRangeInt(
                valueFor(properties, STATS_AVERAGE_SCALE_KEY),
                STATS_AVERAGE_SCALE_KEY,
                0,
                10);
        this.redisPassword = loadRedisPassword(environment);
    }

    public String getHttpHost() {
        return httpHost;
    }

    public int getHttpPort() {
        return httpPort;
    }

    public String getHttpBasePath() {
        return httpBasePath;
    }

    public int getHttpWorkerThreads() {
        return httpWorkerThreads;
    }

    public int getHttpShutdownTimeoutMs() {
        return httpShutdownTimeoutMs;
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

    public String getRedisKeyInvoicePrefix() {
        return redisKeyInvoicePrefix;
    }

    public String getRedisKeyClientPrefix() {
        return redisKeyClientPrefix;
    }

    public String getRedisIndexAll() {
        return redisIndexAll;
    }

    public String getRedisIndexStatusPrefix() {
        return redisIndexStatusPrefix;
    }

    public int getStatsAverageScale() {
        return statsAverageScale;
    }

    public Optional<String> getRedisPassword() {
        return redisPassword;
    }

    public URI httpBaseUri() {
        try {
            return new URI("http", null, httpHost, httpPort, httpBasePath, null, null);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Configured HTTP endpoint is invalid", e);
        }
    }

    @Override
    public String toString() {
        return "RestApiConfig{"
                + "httpHost='" + httpHost + '\''
                + ", httpPort=" + httpPort
                + ", httpBasePath='" + httpBasePath + '\''
                + ", httpWorkerThreads=" + httpWorkerThreads
                + ", httpShutdownTimeoutMs=" + httpShutdownTimeoutMs
                + ", redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", redisKeyInvoicePrefix='" + redisKeyInvoicePrefix + '\''
                + ", redisKeyClientPrefix='" + redisKeyClientPrefix + '\''
                + ", redisIndexAll='" + redisIndexAll + '\''
                + ", redisIndexStatusPrefix='" + redisIndexStatusPrefix + '\''
                + ", statsAverageScale=" + statsAverageScale
                + ", redisPasswordPresent=" + redisPassword.isPresent()
                + '}';
    }

    private static Properties loadProperties() {
        Properties properties = new Properties();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        InputStream input = classLoader == null
                ? RestApiConfig.class.getClassLoader().getResourceAsStream(CONFIG_RESOURCE)
                : classLoader.getResourceAsStream(CONFIG_RESOURCE);
        if (input == null) {
            throw new IllegalStateException("Missing configuration resource " + CONFIG_RESOURCE);
        }
        try (input) {
            properties.load(input);
        } catch (IOException e) {
            throw new IllegalStateException("Could not load configuration resource " + CONFIG_RESOURCE, e);
        }
        return properties;
    }

    private static String valueFor(Properties properties, String key) {
        String override = System.getProperty(key);
        if (override != null) {
            return override;
        }
        return properties.getProperty(key);
    }

    private static Optional<String> loadRedisPassword(Function<String, String> environment) {
        Optional<String> systemProperty = optionalTrimmed(System.getProperty(REDIS_PASSWORD_KEY));
        if (systemProperty.isPresent()) {
            return systemProperty;
        }
        return optionalTrimmed(environment.apply(REDIS_PASSWORD_ENV_KEY));
    }

    private static Optional<String> optionalTrimmed(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String trimmed = value.trim();
        return trimmed.isBlank() ? Optional.empty() : Optional.of(trimmed);
    }

    private static String normalizeBasePath(String value) {
        String raw = requireNotBlank(value, HTTP_BASE_PATH_KEY);
        if (!raw.startsWith("/") || !raw.endsWith("/")) {
            throw new IllegalArgumentException(HTTP_BASE_PATH_KEY + " must start and end with /");
        }
        String normalized = raw.replaceAll("/{2,}", "/");
        if (!normalized.startsWith("/") || !normalized.endsWith("/")) {
            throw new IllegalArgumentException(HTTP_BASE_PATH_KEY + " must start and end with /");
        }
        return normalized;
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null) {
            throw new IllegalArgumentException(key + " must not be null");
        }
        String trimmed = value.trim();
        if (trimmed.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return trimmed;
    }

    private static int parsePort(String value, String key, boolean allowZero) {
        int port = parseInt(value, key);
        int minimum = allowZero ? 0 : 1;
        if (port < minimum || port > 65535) {
            throw new IllegalArgumentException(key + " must be between " + minimum + " and 65535");
        }
        return port;
    }

    private static int parsePositiveInt(String value, String key) {
        int parsed = parseInt(value, key);
        if (parsed <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }
        return parsed;
    }

    private static int parseZeroOrPositiveInt(String value, String key) {
        int parsed = parseInt(value, key);
        if (parsed < 0) {
            throw new IllegalArgumentException(key + " must be zero or greater");
        }
        return parsed;
    }

    private static int parseRangeInt(String value, String key, int minimum, int maximum) {
        int parsed = parseInt(value, key);
        if (parsed < minimum || parsed > maximum) {
            throw new IllegalArgumentException(key + " must be between " + minimum + " and " + maximum);
        }
        return parsed;
    }

    private static int parseInt(String value, String key) {
        String trimmed = requireNotBlank(value, key);
        try {
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
    }
}
