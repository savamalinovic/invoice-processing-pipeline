package org.unibl.etf.invoice.aggregator.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

public class AggregatorConfig {
    private static final String CONFIG_RESOURCE = "aggregator.properties";
    private static final String REDIS_PASSWORD_ENV_KEY = "REDIS_PASSWORD";
    private static final String RABBITMQ_PASSWORD_ENV_KEY = "RABBITMQ_PASSWORD";
    private static final String RABBITMQ_HOST_KEY = "rabbitmq.host";
    private static final String RABBITMQ_PORT_KEY = "rabbitmq.port";
    private static final String RABBITMQ_VIRTUAL_HOST_KEY = "rabbitmq.virtual.host";
    private static final String RABBITMQ_USERNAME_KEY = "rabbitmq.username";
    private static final String RABBITMQ_CONNECTION_TIMEOUT_MS_KEY = "rabbitmq.connection.timeout.ms";
    private static final String RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY =
            "rabbitmq.requested.heartbeat.seconds";
    private static final String RABBITMQ_CONSUMER_PREFETCH_KEY = "rabbitmq.consumer.prefetch";
    private static final String RABBITMQ_CONSUMER_COUNT_KEY = "rabbitmq.consumer.count";
    private static final String RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY = "rabbitmq.shutdown.timeout.ms";
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private static final String REDIS_HOST_KEY = "redis.host";
    private static final String REDIS_PORT_KEY = "redis.port";
    private static final String REDIS_DATABASE_KEY = "redis.database";
    private static final String REDIS_CONNECT_TIMEOUT_MS_KEY = "redis.connect.timeout.ms";
    private static final String REDIS_SOCKET_TIMEOUT_MS_KEY = "redis.socket.timeout.ms";
    private static final String REDIS_POOL_MAX_TOTAL_KEY = "redis.pool.max.total";
    private static final String REDIS_POOL_MAX_IDLE_KEY = "redis.pool.max.idle";
    private static final String REDIS_POOL_MIN_IDLE_KEY = "redis.pool.min.idle";
    private static final String REDIS_KEY_INVOICE_PREFIX_KEY = "redis.key.invoice.prefix";
    private static final String REDIS_KEY_EVENT_PREFIX_KEY = "redis.key.event.prefix";
    private static final String REDIS_KEY_CLIENT_PREFIX_KEY = "redis.key.client.prefix";
    private static final String REDIS_INDEX_ALL_KEY = "redis.index.all";
    private static final String REDIS_INDEX_STATUS_PREFIX_KEY = "redis.index.status.prefix";
    private static final String REDIS_TRANSACTION_MAX_RETRIES_KEY = "redis.transaction.max.retries";
    private static final String REDIS_SHUTDOWN_TIMEOUT_MS_KEY = "redis.shutdown.timeout.ms";
    private static final String REDIS_PASSWORD_KEY = "redis.password";
    private static final String MULTICAST_GROUP_KEY = "multicast.group";
    private static final String MULTICAST_PORT_KEY = "multicast.port";
    private static final String MULTICAST_TTL_KEY = "multicast.ttl";
    private static final String MULTICAST_MAX_PACKET_BYTES_KEY = "multicast.max.packet.bytes";
    private static final String MULTICAST_NETWORK_INTERFACE_KEY = "multicast.network.interface";
    private static final int MAX_UDP_PAYLOAD_BYTES = 65507;

    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int redisConnectTimeoutMs;
    private final int redisSocketTimeoutMs;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final String redisKeyInvoicePrefix;
    private final String redisKeyEventPrefix;
    private final String redisKeyClientPrefix;
    private final String redisIndexAll;
    private final String redisIndexStatusPrefix;
    private final int redisTransactionMaxRetries;
    private final int redisShutdownTimeoutMs;
    private final Optional<String> redisPassword;
    private final String rabbitMqHost;
    private final int rabbitMqPort;
    private final String rabbitMqVirtualHost;
    private final String rabbitMqUsername;
    private final int rabbitMqConnectionTimeoutMs;
    private final int rabbitMqRequestedHeartbeatSeconds;
    private final int rabbitMqConsumerPrefetch;
    private final int rabbitMqConsumerCount;
    private final int rabbitMqShutdownTimeoutMs;
    private final Optional<String> rabbitMqPassword;
    private final String multicastGroup;
    private final int multicastPort;
    private final int multicastTtl;
    private final int multicastMaxPacketBytes;
    private final Optional<String> multicastNetworkInterface;

    public AggregatorConfig() {
        this(System::getenv);
    }

    AggregatorConfig(Function<String, String> environment) {
        if (environment == null) {
            throw new IllegalArgumentException("environment must not be null");
        }

        Properties properties = loadProperties();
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
        this.redisKeyInvoicePrefix = requireNotBlank(
                valueFor(properties, REDIS_KEY_INVOICE_PREFIX_KEY),
                REDIS_KEY_INVOICE_PREFIX_KEY);
        this.redisKeyEventPrefix = requireNotBlank(
                valueFor(properties, REDIS_KEY_EVENT_PREFIX_KEY),
                REDIS_KEY_EVENT_PREFIX_KEY);
        this.redisKeyClientPrefix = requireNotBlank(
                valueFor(properties, REDIS_KEY_CLIENT_PREFIX_KEY),
                REDIS_KEY_CLIENT_PREFIX_KEY);
        this.redisIndexAll = requireNotBlank(valueFor(properties, REDIS_INDEX_ALL_KEY), REDIS_INDEX_ALL_KEY);
        this.redisIndexStatusPrefix = requireNotBlank(
                valueFor(properties, REDIS_INDEX_STATUS_PREFIX_KEY),
                REDIS_INDEX_STATUS_PREFIX_KEY);
        this.redisTransactionMaxRetries = parseRangeInt(
                valueFor(properties, REDIS_TRANSACTION_MAX_RETRIES_KEY),
                REDIS_TRANSACTION_MAX_RETRIES_KEY,
                1,
                1000);
        this.redisShutdownTimeoutMs = parsePositiveInt(
                valueFor(properties, REDIS_SHUTDOWN_TIMEOUT_MS_KEY),
                REDIS_SHUTDOWN_TIMEOUT_MS_KEY);
        this.redisPassword = loadRedisPassword(environment);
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
        this.rabbitMqPassword = loadRabbitMqPassword(environment);
        this.multicastGroup = parseMulticastGroup(valueFor(properties, MULTICAST_GROUP_KEY));
        this.multicastPort = parsePort(valueFor(properties, MULTICAST_PORT_KEY), MULTICAST_PORT_KEY);
        this.multicastTtl = parseRangeInt(valueFor(properties, MULTICAST_TTL_KEY), MULTICAST_TTL_KEY, 0, 255);
        this.multicastMaxPacketBytes = parseRangeInt(
                valueFor(properties, MULTICAST_MAX_PACKET_BYTES_KEY),
                MULTICAST_MAX_PACKET_BYTES_KEY,
                1,
                MAX_UDP_PAYLOAD_BYTES);
        this.multicastNetworkInterface = optionalTrimmed(valueFor(properties, MULTICAST_NETWORK_INTERFACE_KEY));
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

    public String getRedisKeyEventPrefix() {
        return redisKeyEventPrefix;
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

    public int getRedisTransactionMaxRetries() {
        return redisTransactionMaxRetries;
    }

    public int getRedisShutdownTimeoutMs() {
        return redisShutdownTimeoutMs;
    }

    public Optional<String> getRedisPassword() {
        return redisPassword;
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

    public Optional<String> getRabbitMqPassword() {
        return rabbitMqPassword;
    }

    public String getMulticastGroup() {
        return multicastGroup;
    }

    public int getMulticastPort() {
        return multicastPort;
    }

    public int getMulticastTtl() {
        return multicastTtl;
    }

    public int getMulticastMaxPacketBytes() {
        return multicastMaxPacketBytes;
    }

    public Optional<String> getMulticastNetworkInterface() {
        return multicastNetworkInterface;
    }

    @Override
    public String toString() {
        return "AggregatorConfig{"
                + "redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", redisConnectTimeoutMs=" + redisConnectTimeoutMs
                + ", redisSocketTimeoutMs=" + redisSocketTimeoutMs
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", redisKeyInvoicePrefix='" + redisKeyInvoicePrefix + '\''
                + ", redisKeyEventPrefix='" + redisKeyEventPrefix + '\''
                + ", redisKeyClientPrefix='" + redisKeyClientPrefix + '\''
                + ", redisIndexAll='" + redisIndexAll + '\''
                + ", redisIndexStatusPrefix='" + redisIndexStatusPrefix + '\''
                + ", redisTransactionMaxRetries=" + redisTransactionMaxRetries
                + ", redisShutdownTimeoutMs=" + redisShutdownTimeoutMs
                + ", redisPasswordPresent=" + redisPassword.isPresent()
                + ", rabbitMqHost='" + rabbitMqHost + '\''
                + ", rabbitMqPort=" + rabbitMqPort
                + ", rabbitMqVirtualHost='" + rabbitMqVirtualHost + '\''
                + ", rabbitMqUsername='" + rabbitMqUsername + '\''
                + ", rabbitMqConnectionTimeoutMs=" + rabbitMqConnectionTimeoutMs
                + ", rabbitMqRequestedHeartbeatSeconds=" + rabbitMqRequestedHeartbeatSeconds
                + ", rabbitMqConsumerPrefetch=" + rabbitMqConsumerPrefetch
                + ", rabbitMqConsumerCount=" + rabbitMqConsumerCount
                + ", rabbitMqShutdownTimeoutMs=" + rabbitMqShutdownTimeoutMs
                + ", rabbitMqPasswordPresent=" + rabbitMqPassword.isPresent()
                + ", multicastGroup='" + multicastGroup + '\''
                + ", multicastPort=" + multicastPort
                + ", multicastTtl=" + multicastTtl
                + ", multicastMaxPacketBytes=" + multicastMaxPacketBytes
                + ", multicastNetworkInterface=" + multicastNetworkInterface.orElse("")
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
        int port = parseInteger(value, key);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(key + " must be between 1 and 65535");
        }
        return port;
    }

    private static int parsePositiveInt(String value, String key) {
        int parsed = parseInteger(value, key);
        if (parsed <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }
        return parsed;
    }

    private static int parseZeroOrPositiveInt(String value, String key) {
        int parsed = parseInteger(value, key);
        if (parsed < 0) {
            throw new IllegalArgumentException(key + " must be zero or greater");
        }
        return parsed;
    }

    private static int parseRangeInt(String value, String key, int minimum, int maximum) {
        int parsed = parseInteger(value, key);
        if (parsed < minimum || parsed > maximum) {
            throw new IllegalArgumentException(key + " must be between " + minimum + " and " + maximum);
        }
        return parsed;
    }

    private static String parseMulticastGroup(String value) {
        String text = requireNotBlank(value, MULTICAST_GROUP_KEY);
        if (!text.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            throw new IllegalArgumentException(MULTICAST_GROUP_KEY + " must be an IP address, not a hostname");
        }
        try {
            InetAddress address = InetAddress.getByName(text);
            if (!address.isMulticastAddress()) {
                throw new IllegalArgumentException(MULTICAST_GROUP_KEY + " must be a multicast address");
            }
            return address.getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(MULTICAST_GROUP_KEY + " must be a valid IP address", e);
        }
    }

    private static int parseInteger(String value, String key) {
        String text = requireNotBlank(value, key);
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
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

    private static Optional<String> optionalTrimmed(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String trimmed = value.trim();
        return trimmed.isBlank() ? Optional.empty() : Optional.of(trimmed);
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
    }
}
