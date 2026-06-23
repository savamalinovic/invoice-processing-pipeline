package org.unibl.etf.invoice.approval.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApprovalConfigTest {
    private static final String RABBITMQ_PASSWORD_ENV_KEY = "RABBITMQ_PASSWORD";
    private static final String RABBITMQ_HOST_KEY = "rabbitmq.host";
    private static final String RABBITMQ_PORT_KEY = "rabbitmq.port";
    private static final String RABBITMQ_VIRTUAL_HOST_KEY = "rabbitmq.virtual.host";
    private static final String RABBITMQ_USERNAME_KEY = "rabbitmq.username";
    private static final String RABBITMQ_CONNECTION_TIMEOUT_MS_KEY = "rabbitmq.connection.timeout.ms";
    private static final String RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY = "rabbitmq.requested.heartbeat.seconds";
    private static final String RABBITMQ_CONSUMER_PREFETCH_KEY = "rabbitmq.consumer.prefetch";
    private static final String RABBITMQ_CONSUMER_COUNT_KEY = "rabbitmq.consumer.count";
    private static final String RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY =
            "rabbitmq.publisher.confirm.timeout.ms";
    private static final String RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY = "rabbitmq.shutdown.timeout.ms";
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private static final String APPROVAL_AUTO_THRESHOLD_BAM_KEY = "approval.auto.threshold.bam";
    private static final String[] MANAGED_SYSTEM_PROPERTIES = {
            RABBITMQ_HOST_KEY,
            RABBITMQ_PORT_KEY,
            RABBITMQ_VIRTUAL_HOST_KEY,
            RABBITMQ_USERNAME_KEY,
            RABBITMQ_CONNECTION_TIMEOUT_MS_KEY,
            RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY,
            RABBITMQ_CONSUMER_PREFETCH_KEY,
            RABBITMQ_CONSUMER_COUNT_KEY,
            RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY,
            RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY,
            RABBITMQ_PASSWORD_KEY,
            APPROVAL_AUTO_THRESHOLD_BAM_KEY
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
        ApprovalConfig config = configWithoutEnvironmentPassword();

        assertEquals("127.0.0.1", config.getRabbitMqHost());
        assertEquals(5672, config.getRabbitMqPort());
        assertEquals("/invoice-processing", config.getRabbitMqVirtualHost());
        assertEquals("invoice_app", config.getRabbitMqUsername());
        assertEquals(5000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(30, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(10, config.getRabbitMqConsumerPrefetch());
        assertEquals(4, config.getRabbitMqConsumerCount());
        assertEquals(5000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertEquals(5000, config.getRabbitMqShutdownTimeoutMs());
        assertTrue(config.getRabbitMqPassword().isEmpty());
        assertEquals(new BigDecimal("100.00"), config.getApprovalAutoThresholdBam());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(RABBITMQ_HOST_KEY, "rabbit.local");
        System.setProperty(RABBITMQ_PORT_KEY, "5673");
        System.setProperty(RABBITMQ_VIRTUAL_HOST_KEY, "/test-vhost");
        System.setProperty(RABBITMQ_USERNAME_KEY, "approval");
        System.setProperty(RABBITMQ_CONNECTION_TIMEOUT_MS_KEY, "6000");
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, "45");
        System.setProperty(RABBITMQ_CONSUMER_PREFETCH_KEY, "7");
        System.setProperty(RABBITMQ_CONSUMER_COUNT_KEY, "2");
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, "4000");
        System.setProperty(RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY, "3000");
        System.setProperty(APPROVAL_AUTO_THRESHOLD_BAM_KEY, "250.50");

        ApprovalConfig config = configWithoutEnvironmentPassword();

        assertEquals("rabbit.local", config.getRabbitMqHost());
        assertEquals(5673, config.getRabbitMqPort());
        assertEquals("/test-vhost", config.getRabbitMqVirtualHost());
        assertEquals("approval", config.getRabbitMqUsername());
        assertEquals(6000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(45, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(7, config.getRabbitMqConsumerPrefetch());
        assertEquals(2, config.getRabbitMqConsumerCount());
        assertEquals(4000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertEquals(3000, config.getRabbitMqShutdownTimeoutMs());
        assertEquals(new BigDecimal("250.50"), config.getApprovalAutoThresholdBam());
    }

    @Test
    void passwordComesFromSystemPropertyWhenPresent() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-system-secret");

        ApprovalConfig config = new ApprovalConfig(environmentPassword("rabbit-environment-secret"));

        assertEquals("rabbit-system-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void passwordFallsBackToEnvironmentProvider() {
        ApprovalConfig config = new ApprovalConfig(environmentPassword("rabbit-environment-secret"));

        assertEquals("rabbit-environment-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void passwordIsAbsentFromTextualOutput() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-secret");

        String text = configWithoutEnvironmentPassword().toString();

        assertFalse(text.contains("rabbit-secret"));
        assertTrue(text.contains("rabbitMqPasswordPresent=true"));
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
    void invalidConfirmTimeoutsAreRejected(String timeout) {
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidShutdownTimeoutsAreRejected(String timeout) {
        System.setProperty(RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01", "not-a-number"})
    void invalidThresholdsAreRejected(String threshold) {
        System.setProperty(APPROVAL_AUTO_THRESHOLD_BAM_KEY, threshold);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    private ApprovalConfig configWithoutEnvironmentPassword() {
        return new ApprovalConfig(key -> null);
    }

    private static Function<String, String> environmentPassword(String password) {
        return key -> RABBITMQ_PASSWORD_ENV_KEY.equals(key) ? password : null;
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
