package org.unibl.etf.invoice.parser.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

public class ParserConfig {
    private static final String CONFIG_RESOURCE = "parser.properties";
    private static final String REDIS_PASSWORD_ENV_KEY = "REDIS_PASSWORD";
    private static final String RABBITMQ_PASSWORD_ENV_KEY = "RABBITMQ_PASSWORD";
    private static final String VALIDATOR_RMI_HOST_KEY = "validator.rmi.host";
    private static final String VALIDATOR_RMI_PORT_KEY = "validator.rmi.port";
    private static final String VALIDATOR_RMI_SERVICE_NAME_KEY = "validator.rmi.service.name";
    private static final String PARSER_TCP_BIND_HOST_KEY = "parser.tcp.bind.host";
    private static final String PARSER_TCP_PORT_KEY = "parser.tcp.port";
    private static final String PARSER_TCP_WORKER_THREADS_KEY = "parser.tcp.worker.threads";
    private static final String PARSER_TCP_QUEUE_CAPACITY_KEY = "parser.tcp.queue.capacity";
    private static final String PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY = "parser.tcp.socket.read.timeout.ms";
    private static final String PARSER_TCP_MAX_FILENAME_BYTES_KEY = "parser.tcp.max.filename.bytes";
    private static final String PARSER_TCP_MAX_XML_BYTES_KEY = "parser.tcp.max.xml.bytes";
    private static final String REDIS_HOST_KEY = "redis.host";
    private static final String REDIS_PORT_KEY = "redis.port";
    private static final String REDIS_DATABASE_KEY = "redis.database";
    private static final String REDIS_CONNECT_TIMEOUT_MS_KEY = "redis.connect.timeout.ms";
    private static final String REDIS_SOCKET_TIMEOUT_MS_KEY = "redis.socket.timeout.ms";
    private static final String REDIS_POOL_MAX_TOTAL_KEY = "redis.pool.max.total";
    private static final String REDIS_POOL_MAX_IDLE_KEY = "redis.pool.max.idle";
    private static final String REDIS_POOL_MIN_IDLE_KEY = "redis.pool.min.idle";
    private static final String REDIS_KEY_DEDUP_PREFIX_KEY = "redis.key.dedup.prefix";
    private static final String REDIS_PASSWORD_KEY = "redis.password";
    private static final String RABBITMQ_HOST_KEY = "rabbitmq.host";
    private static final String RABBITMQ_PORT_KEY = "rabbitmq.port";
    private static final String RABBITMQ_VIRTUAL_HOST_KEY = "rabbitmq.virtual.host";
    private static final String RABBITMQ_USERNAME_KEY = "rabbitmq.username";
    private static final String RABBITMQ_CONNECTION_TIMEOUT_MS_KEY = "rabbitmq.connection.timeout.ms";
    private static final String RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY = "rabbitmq.requested.heartbeat.seconds";
    private static final String RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY =
            "rabbitmq.publisher.confirm.timeout.ms";
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";

    private final String validatorRmiHost;
    private final int validatorRmiPort;
    private final String validatorRmiServiceName;
    private final String parserTcpBindHost;
    private final int parserTcpPort;
    private final int parserTcpWorkerThreads;
    private final int parserTcpQueueCapacity;
    private final int parserTcpSocketReadTimeoutMs;
    private final int parserTcpMaxFilenameBytes;
    private final int parserTcpMaxXmlBytes;
    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int redisConnectTimeoutMs;
    private final int redisSocketTimeoutMs;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final String redisKeyDedupPrefix;
    private final Optional<String> redisPassword;
    private final String rabbitMqHost;
    private final int rabbitMqPort;
    private final String rabbitMqVirtualHost;
    private final String rabbitMqUsername;
    private final int rabbitMqConnectionTimeoutMs;
    private final int rabbitMqRequestedHeartbeatSeconds;
    private final int rabbitMqPublisherConfirmTimeoutMs;
    private final Optional<String> rabbitMqPassword;

    public ParserConfig() {
        this(System::getenv);
    }

    ParserConfig(Function<String, String> environment) {
        if (environment == null) {
            throw new IllegalArgumentException("environment must not be null");
        }

        Properties properties = loadProperties();
        this.validatorRmiHost = requireNotBlank(valueFor(properties, VALIDATOR_RMI_HOST_KEY), VALIDATOR_RMI_HOST_KEY);
        this.validatorRmiPort = parsePort(valueFor(properties, VALIDATOR_RMI_PORT_KEY), VALIDATOR_RMI_PORT_KEY);
        this.validatorRmiServiceName = requireNotBlank(
                valueFor(properties, VALIDATOR_RMI_SERVICE_NAME_KEY),
                VALIDATOR_RMI_SERVICE_NAME_KEY);
        this.parserTcpBindHost = requireNotBlank(
                valueFor(properties, PARSER_TCP_BIND_HOST_KEY),
                PARSER_TCP_BIND_HOST_KEY);
        this.parserTcpPort = parsePort(valueFor(properties, PARSER_TCP_PORT_KEY), PARSER_TCP_PORT_KEY);
        this.parserTcpWorkerThreads = parsePositiveInt(
                valueFor(properties, PARSER_TCP_WORKER_THREADS_KEY),
                PARSER_TCP_WORKER_THREADS_KEY);
        this.parserTcpQueueCapacity = parsePositiveInt(
                valueFor(properties, PARSER_TCP_QUEUE_CAPACITY_KEY),
                PARSER_TCP_QUEUE_CAPACITY_KEY);
        this.parserTcpSocketReadTimeoutMs = parsePositiveInt(
                valueFor(properties, PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY),
                PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY);
        this.parserTcpMaxFilenameBytes = parsePositiveInt(
                valueFor(properties, PARSER_TCP_MAX_FILENAME_BYTES_KEY),
                PARSER_TCP_MAX_FILENAME_BYTES_KEY);
        this.parserTcpMaxXmlBytes = parsePositiveInt(
                valueFor(properties, PARSER_TCP_MAX_XML_BYTES_KEY),
                PARSER_TCP_MAX_XML_BYTES_KEY);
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
        this.redisKeyDedupPrefix = requireNotBlank(
                valueFor(properties, REDIS_KEY_DEDUP_PREFIX_KEY),
                REDIS_KEY_DEDUP_PREFIX_KEY);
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
        this.rabbitMqPublisherConfirmTimeoutMs = parsePositiveInt(
                valueFor(properties, RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY),
                RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY);
        this.rabbitMqPassword = loadRabbitMqPassword(environment);
    }

    public String getValidatorRmiHost() {
        return validatorRmiHost;
    }

    public int getValidatorRmiPort() {
        return validatorRmiPort;
    }

    public String getValidatorRmiServiceName() {
        return validatorRmiServiceName;
    }

    public String getParserTcpBindHost() {
        return parserTcpBindHost;
    }

    public int getParserTcpPort() {
        return parserTcpPort;
    }

    public int getParserTcpWorkerThreads() {
        return parserTcpWorkerThreads;
    }

    public int getParserTcpQueueCapacity() {
        return parserTcpQueueCapacity;
    }

    public int getParserTcpSocketReadTimeoutMs() {
        return parserTcpSocketReadTimeoutMs;
    }

    public int getParserTcpMaxFilenameBytes() {
        return parserTcpMaxFilenameBytes;
    }

    public int getParserTcpMaxXmlBytes() {
        return parserTcpMaxXmlBytes;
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

    public String getRedisKeyDedupPrefix() {
        return redisKeyDedupPrefix;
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

    public int getRabbitMqPublisherConfirmTimeoutMs() {
        return rabbitMqPublisherConfirmTimeoutMs;
    }

    public Optional<String> getRabbitMqPassword() {
        return rabbitMqPassword;
    }

    @Override
    public String toString() {
        return "ParserConfig{"
                + "validatorRmiHost='" + validatorRmiHost + '\''
                + ", validatorRmiPort=" + validatorRmiPort
                + ", validatorRmiServiceName='" + validatorRmiServiceName + '\''
                + ", parserTcpBindHost='" + parserTcpBindHost + '\''
                + ", parserTcpPort=" + parserTcpPort
                + ", parserTcpWorkerThreads=" + parserTcpWorkerThreads
                + ", parserTcpQueueCapacity=" + parserTcpQueueCapacity
                + ", parserTcpSocketReadTimeoutMs=" + parserTcpSocketReadTimeoutMs
                + ", parserTcpMaxFilenameBytes=" + parserTcpMaxFilenameBytes
                + ", parserTcpMaxXmlBytes=" + parserTcpMaxXmlBytes
                + ", redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", redisConnectTimeoutMs=" + redisConnectTimeoutMs
                + ", redisSocketTimeoutMs=" + redisSocketTimeoutMs
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", redisKeyDedupPrefix='" + redisKeyDedupPrefix + '\''
                + ", redisPasswordPresent=" + redisPassword.isPresent()
                + ", rabbitMqHost='" + rabbitMqHost + '\''
                + ", rabbitMqPort=" + rabbitMqPort
                + ", rabbitMqVirtualHost='" + rabbitMqVirtualHost + '\''
                + ", rabbitMqUsername='" + rabbitMqUsername + '\''
                + ", rabbitMqConnectionTimeoutMs=" + rabbitMqConnectionTimeoutMs
                + ", rabbitMqRequestedHeartbeatSeconds=" + rabbitMqRequestedHeartbeatSeconds
                + ", rabbitMqPublisherConfirmTimeoutMs=" + rabbitMqPublisherConfirmTimeoutMs
                + ", rabbitMqPasswordPresent=" + rabbitMqPassword.isPresent()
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
