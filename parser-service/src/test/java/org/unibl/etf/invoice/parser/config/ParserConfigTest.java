package org.unibl.etf.invoice.parser.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ParserConfigTest {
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
    private static final String[] MANAGED_SYSTEM_PROPERTIES = {
            VALIDATOR_RMI_HOST_KEY,
            VALIDATOR_RMI_PORT_KEY,
            VALIDATOR_RMI_SERVICE_NAME_KEY,
            PARSER_TCP_BIND_HOST_KEY,
            PARSER_TCP_PORT_KEY,
            PARSER_TCP_WORKER_THREADS_KEY,
            PARSER_TCP_QUEUE_CAPACITY_KEY,
            PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY,
            PARSER_TCP_MAX_FILENAME_BYTES_KEY,
            PARSER_TCP_MAX_XML_BYTES_KEY,
            REDIS_HOST_KEY,
            REDIS_PORT_KEY,
            REDIS_DATABASE_KEY,
            REDIS_CONNECT_TIMEOUT_MS_KEY,
            REDIS_SOCKET_TIMEOUT_MS_KEY,
            REDIS_POOL_MAX_TOTAL_KEY,
            REDIS_POOL_MAX_IDLE_KEY,
            REDIS_POOL_MIN_IDLE_KEY,
            REDIS_KEY_DEDUP_PREFIX_KEY,
            REDIS_PASSWORD_KEY,
            RABBITMQ_HOST_KEY,
            RABBITMQ_PORT_KEY,
            RABBITMQ_VIRTUAL_HOST_KEY,
            RABBITMQ_USERNAME_KEY,
            RABBITMQ_CONNECTION_TIMEOUT_MS_KEY,
            RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY,
            RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY,
            RABBITMQ_PASSWORD_KEY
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
        ParserConfig config = configWithoutEnvironmentPassword();

        assertEquals("127.0.0.1", config.getValidatorRmiHost());
        assertEquals(1099, config.getValidatorRmiPort());
        assertEquals("InvoiceValidationService", config.getValidatorRmiServiceName());
        assertEquals("127.0.0.1", config.getParserTcpBindHost());
        assertEquals(5000, config.getParserTcpPort());
        assertEquals(8, config.getParserTcpWorkerThreads());
        assertEquals(200, config.getParserTcpQueueCapacity());
        assertEquals(10000, config.getParserTcpSocketReadTimeoutMs());
        assertEquals(1024, config.getParserTcpMaxFilenameBytes());
        assertEquals(10485760, config.getParserTcpMaxXmlBytes());
        assertEquals("127.0.0.1", config.getRedisHost());
        assertEquals(6379, config.getRedisPort());
        assertEquals(0, config.getRedisDatabase());
        assertEquals(2000, config.getRedisConnectTimeoutMs());
        assertEquals(2000, config.getRedisSocketTimeoutMs());
        assertEquals(16, config.getRedisPoolMaxTotal());
        assertEquals(8, config.getRedisPoolMaxIdle());
        assertEquals(1, config.getRedisPoolMinIdle());
        assertEquals("invoice:dedup:", config.getRedisKeyDedupPrefix());
        assertTrue(config.getRedisPassword().isEmpty());
        assertEquals("127.0.0.1", config.getRabbitMqHost());
        assertEquals(5672, config.getRabbitMqPort());
        assertEquals("/invoice-processing", config.getRabbitMqVirtualHost());
        assertEquals("invoice_app", config.getRabbitMqUsername());
        assertEquals(5000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(30, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(5000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertTrue(config.getRabbitMqPassword().isEmpty());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(VALIDATOR_RMI_HOST_KEY, "localhost");
        System.setProperty(VALIDATOR_RMI_PORT_KEY, "2099");
        System.setProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, "CustomValidator");
        System.setProperty(PARSER_TCP_BIND_HOST_KEY, "0.0.0.0");
        System.setProperty(PARSER_TCP_PORT_KEY, "6000");
        System.setProperty(PARSER_TCP_WORKER_THREADS_KEY, "4");
        System.setProperty(PARSER_TCP_QUEUE_CAPACITY_KEY, "50");
        System.setProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY, "2500");
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, "256");
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, "4096");
        System.setProperty(REDIS_HOST_KEY, "redis.local");
        System.setProperty(REDIS_PORT_KEY, "6380");
        System.setProperty(REDIS_DATABASE_KEY, "3");
        System.setProperty(REDIS_CONNECT_TIMEOUT_MS_KEY, "3000");
        System.setProperty(REDIS_SOCKET_TIMEOUT_MS_KEY, "3500");
        System.setProperty(REDIS_POOL_MAX_TOTAL_KEY, "20");
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, "10");
        System.setProperty(REDIS_POOL_MIN_IDLE_KEY, "2");
        System.setProperty(REDIS_KEY_DEDUP_PREFIX_KEY, "test:dedup:");
        System.setProperty(RABBITMQ_HOST_KEY, "rabbit.local");
        System.setProperty(RABBITMQ_PORT_KEY, "5673");
        System.setProperty(RABBITMQ_VIRTUAL_HOST_KEY, "/test-vhost");
        System.setProperty(RABBITMQ_USERNAME_KEY, "parser");
        System.setProperty(RABBITMQ_CONNECTION_TIMEOUT_MS_KEY, "6000");
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, "45");
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, "7000");

        ParserConfig config = configWithoutEnvironmentPassword();

        assertEquals("localhost", config.getValidatorRmiHost());
        assertEquals(2099, config.getValidatorRmiPort());
        assertEquals("CustomValidator", config.getValidatorRmiServiceName());
        assertEquals("0.0.0.0", config.getParserTcpBindHost());
        assertEquals(6000, config.getParserTcpPort());
        assertEquals(4, config.getParserTcpWorkerThreads());
        assertEquals(50, config.getParserTcpQueueCapacity());
        assertEquals(2500, config.getParserTcpSocketReadTimeoutMs());
        assertEquals(256, config.getParserTcpMaxFilenameBytes());
        assertEquals(4096, config.getParserTcpMaxXmlBytes());
        assertEquals("redis.local", config.getRedisHost());
        assertEquals(6380, config.getRedisPort());
        assertEquals(3, config.getRedisDatabase());
        assertEquals(3000, config.getRedisConnectTimeoutMs());
        assertEquals(3500, config.getRedisSocketTimeoutMs());
        assertEquals(20, config.getRedisPoolMaxTotal());
        assertEquals(10, config.getRedisPoolMaxIdle());
        assertEquals(2, config.getRedisPoolMinIdle());
        assertEquals("test:dedup:", config.getRedisKeyDedupPrefix());
        assertEquals("rabbit.local", config.getRabbitMqHost());
        assertEquals(5673, config.getRabbitMqPort());
        assertEquals("/test-vhost", config.getRabbitMqVirtualHost());
        assertEquals("parser", config.getRabbitMqUsername());
        assertEquals(6000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(45, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(7000, config.getRabbitMqPublisherConfirmTimeoutMs());
    }

    @Test
    void redisPasswordComesFromSystemPropertyWhenPresent() {
        System.setProperty(REDIS_PASSWORD_KEY, "system-secret");

        ParserConfig config = new ParserConfig(environmentPassword("environment-secret"));

        assertEquals("system-secret", config.getRedisPassword().orElseThrow());
    }

    @Test
    void redisPasswordFallsBackToEnvironmentProvider() {
        ParserConfig config = new ParserConfig(environmentPassword("environment-secret"));

        assertEquals("environment-secret", config.getRedisPassword().orElseThrow());
    }

    @Test
    void redisPasswordIsNotIncludedInToString() {
        System.setProperty(REDIS_PASSWORD_KEY, "very-secret");

        String text = configWithoutEnvironmentPassword().toString();

        assertFalse(text.contains("very-secret"));
        assertTrue(text.contains("redisPasswordPresent=true"));
    }

    @Test
    void rabbitMqPasswordComesFromSystemPropertyWhenPresent() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-system-secret");

        ParserConfig config = new ParserConfig(environmentPassword("rabbit-environment-secret"));

        assertEquals("rabbit-system-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void rabbitMqPasswordFallsBackToEnvironmentProvider() {
        ParserConfig config = new ParserConfig(environmentPassword("rabbit-environment-secret"));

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
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidValidatorPortsAreRejected(String port) {
        System.setProperty(VALIDATOR_RMI_PORT_KEY, port);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankValidatorHostIsRejected() {
        System.setProperty(VALIDATOR_RMI_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankServiceNameIsRejected() {
        System.setProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void invalidTcpPortIsRejected() {
        System.setProperty(PARSER_TCP_PORT_KEY, "0");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankTcpBindHostIsRejected() {
        System.setProperty(PARSER_TCP_BIND_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpWorkerThreadsAreRejected(String value) {
        System.setProperty(PARSER_TCP_WORKER_THREADS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpQueueCapacityIsRejected(String value) {
        System.setProperty(PARSER_TCP_QUEUE_CAPACITY_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpReadTimeoutIsRejected(String value) {
        System.setProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpMaxFilenameBytesIsRejected(String value) {
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpMaxXmlBytesIsRejected(String value) {
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRedisHostIsRejected() {
        System.setProperty(REDIS_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidRedisPortsAreRejected(String value) {
        System.setProperty(REDIS_PORT_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRedisDatabasesAreRejected(String value) {
        System.setProperty(REDIS_DATABASE_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRedisConnectTimeoutsAreRejected(String value) {
        System.setProperty(REDIS_CONNECT_TIMEOUT_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRedisSocketTimeoutsAreRejected(String value) {
        System.setProperty(REDIS_SOCKET_TIMEOUT_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRedisMaxTotalValuesAreRejected(String value) {
        System.setProperty(REDIS_POOL_MAX_TOTAL_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRedisMaxIdleValuesAreRejected(String value) {
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void redisMaxIdleGreaterThanMaxTotalIsRejected() {
        System.setProperty(REDIS_POOL_MAX_TOTAL_KEY, "4");
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, "5");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRedisMinIdleValuesAreRejected(String value) {
        System.setProperty(REDIS_POOL_MIN_IDLE_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void redisMinIdleGreaterThanMaxIdleIsRejected() {
        System.setProperty(REDIS_POOL_MAX_IDLE_KEY, "2");
        System.setProperty(REDIS_POOL_MIN_IDLE_KEY, "3");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRedisKeyPrefixIsRejected() {
        System.setProperty(REDIS_KEY_DEDUP_PREFIX_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRabbitMqHostIsRejected() {
        System.setProperty(RABBITMQ_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidRabbitMqPortsAreRejected(String value) {
        System.setProperty(RABBITMQ_PORT_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRabbitMqVirtualHostIsRejected() {
        System.setProperty(RABBITMQ_VIRTUAL_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void blankRabbitMqUsernameIsRejected() {
        System.setProperty(RABBITMQ_USERNAME_KEY, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRabbitMqConnectionTimeoutsAreRejected(String value) {
        System.setProperty(RABBITMQ_CONNECTION_TIMEOUT_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "not-a-number"})
    void invalidRabbitMqHeartbeatsAreRejected(String value) {
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidRabbitMqPublisherConfirmTimeoutsAreRejected(String value) {
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    private ParserConfig configWithoutEnvironmentPassword() {
        return new ParserConfig(key -> null);
    }

    private static Function<String, String> environmentPassword(String password) {
        return key -> REDIS_PASSWORD_ENV_KEY.equals(key) || RABBITMQ_PASSWORD_ENV_KEY.equals(key) ? password : null;
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
