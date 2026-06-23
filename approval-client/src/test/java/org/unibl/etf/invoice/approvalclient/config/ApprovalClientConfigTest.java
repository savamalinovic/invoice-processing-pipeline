package org.unibl.etf.invoice.approvalclient.config;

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

class ApprovalClientConfigTest {
    private static final String RABBITMQ_PASSWORD_ENV_KEY = "RABBITMQ_PASSWORD";
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private static final String RABBITMQ_HOST_KEY = "rabbitmq.host";
    private static final String RABBITMQ_PORT_KEY = "rabbitmq.port";
    private static final String RABBITMQ_VIRTUAL_HOST_KEY = "rabbitmq.virtual.host";
    private static final String RABBITMQ_USERNAME_KEY = "rabbitmq.username";
    private static final String RABBITMQ_CONNECTION_TIMEOUT_MS_KEY = "rabbitmq.connection.timeout.ms";
    private static final String RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY = "rabbitmq.requested.heartbeat.seconds";
    private static final String RABBITMQ_CONSUMER_PREFETCH_KEY = "rabbitmq.consumer.prefetch";
    private static final String RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY =
            "rabbitmq.publisher.confirm.timeout.ms";
    private static final String RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY = "rabbitmq.shutdown.timeout.ms";
    private static final String APPROVAL_DECISION_WORKER_COUNT_KEY = "approval.decision.worker.count";
    private static final String APPROVAL_DECISION_QUEUE_CAPACITY_KEY = "approval.decision.queue.capacity";
    private static final String APPROVAL_REJECTION_REASON_MAX_LENGTH_KEY =
            "approval.rejection.reason.max.length";
    private static final String[] MANAGED_SYSTEM_PROPERTIES = {
            RABBITMQ_PASSWORD_KEY,
            RABBITMQ_HOST_KEY,
            RABBITMQ_PORT_KEY,
            RABBITMQ_VIRTUAL_HOST_KEY,
            RABBITMQ_USERNAME_KEY,
            RABBITMQ_CONNECTION_TIMEOUT_MS_KEY,
            RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY,
            RABBITMQ_CONSUMER_PREFETCH_KEY,
            RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY,
            RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY,
            APPROVAL_DECISION_WORKER_COUNT_KEY,
            APPROVAL_DECISION_QUEUE_CAPACITY_KEY,
            APPROVAL_REJECTION_REASON_MAX_LENGTH_KEY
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
            if (entry.getValue() == null) {
                System.clearProperty(entry.getKey());
            } else {
                System.setProperty(entry.getKey(), entry.getValue());
            }
        }
    }

    @Test
    void loadsDefaultValues() {
        ApprovalClientConfig config = configWithoutEnvironmentPassword();

        assertEquals("127.0.0.1", config.getRabbitMqHost());
        assertEquals(5672, config.getRabbitMqPort());
        assertEquals("/invoice-processing", config.getRabbitMqVirtualHost());
        assertEquals("invoice_app", config.getRabbitMqUsername());
        assertEquals(5000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(30, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(20, config.getRabbitMqConsumerPrefetch());
        assertEquals(5000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertEquals(5000, config.getRabbitMqShutdownTimeoutMs());
        assertEquals(2, config.getDecisionWorkerCount());
        assertEquals(100, config.getDecisionQueueCapacity());
        assertEquals(1000, config.getRejectionReasonMaxLength());
        assertTrue(config.getRabbitMqPassword().isEmpty());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(RABBITMQ_HOST_KEY, "rabbit.local");
        System.setProperty(RABBITMQ_PORT_KEY, "5673");
        System.setProperty(RABBITMQ_VIRTUAL_HOST_KEY, "/manual");
        System.setProperty(RABBITMQ_USERNAME_KEY, "manual_user");
        System.setProperty(RABBITMQ_CONNECTION_TIMEOUT_MS_KEY, "6000");
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, "45");
        System.setProperty(RABBITMQ_CONSUMER_PREFETCH_KEY, "7");
        System.setProperty(RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY, "4000");
        System.setProperty(RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY, "3000");
        System.setProperty(APPROVAL_DECISION_WORKER_COUNT_KEY, "3");
        System.setProperty(APPROVAL_DECISION_QUEUE_CAPACITY_KEY, "12");
        System.setProperty(APPROVAL_REJECTION_REASON_MAX_LENGTH_KEY, "250");

        ApprovalClientConfig config = configWithoutEnvironmentPassword();

        assertEquals("rabbit.local", config.getRabbitMqHost());
        assertEquals(5673, config.getRabbitMqPort());
        assertEquals("/manual", config.getRabbitMqVirtualHost());
        assertEquals("manual_user", config.getRabbitMqUsername());
        assertEquals(6000, config.getRabbitMqConnectionTimeoutMs());
        assertEquals(45, config.getRabbitMqRequestedHeartbeatSeconds());
        assertEquals(7, config.getRabbitMqConsumerPrefetch());
        assertEquals(4000, config.getRabbitMqPublisherConfirmTimeoutMs());
        assertEquals(3000, config.getRabbitMqShutdownTimeoutMs());
        assertEquals(3, config.getDecisionWorkerCount());
        assertEquals(12, config.getDecisionQueueCapacity());
        assertEquals(250, config.getRejectionReasonMaxLength());
    }

    @Test
    void passwordSystemPropertyPrecedesEnvironment() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "system-secret");

        ApprovalClientConfig config = new ApprovalClientConfig(environmentPassword("environment-secret"));

        assertEquals("system-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void passwordFallsBackToEnvironment() {
        ApprovalClientConfig config = new ApprovalClientConfig(environmentPassword("environment-secret"));

        assertEquals("environment-secret", config.getRabbitMqPassword().orElseThrow());
    }

    @Test
    void passwordIsAbsentFromTextualOutput() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "secret-value");

        String text = configWithoutEnvironmentPassword().toString();

        assertFalse(text.contains("secret-value"));
        assertTrue(text.contains("rabbitMqPasswordPresent=true"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rabbitmq.host", "rabbitmq.virtual.host", "rabbitmq.username"})
    void blankTextFieldsAreRejected(String key) {
        System.setProperty(key, "   ");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidPortsAreRejected(String value) {
        System.setProperty(RABBITMQ_PORT_KEY, value);

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "rabbitmq.connection.timeout.ms",
            "rabbitmq.consumer.prefetch",
            "rabbitmq.publisher.confirm.timeout.ms",
            "rabbitmq.shutdown.timeout.ms",
            "approval.decision.worker.count",
            "approval.decision.queue.capacity",
            "approval.rejection.reason.max.length"
    })
    void positiveIntegerFieldsRejectZero(String key) {
        System.setProperty(key, "0");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void heartbeatRejectsNegativeValue() {
        System.setProperty(RABBITMQ_REQUESTED_HEARTBEAT_SECONDS_KEY, "-1");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    @Test
    void reasonMaximumLengthIsBounded() {
        System.setProperty(APPROVAL_REJECTION_REASON_MAX_LENGTH_KEY, "10001");

        assertThrows(IllegalArgumentException.class, this::configWithoutEnvironmentPassword);
    }

    private ApprovalClientConfig configWithoutEnvironmentPassword() {
        return new ApprovalClientConfig(key -> null);
    }

    private static Function<String, String> environmentPassword(String password) {
        return key -> RABBITMQ_PASSWORD_ENV_KEY.equals(key) ? password : null;
    }
}
