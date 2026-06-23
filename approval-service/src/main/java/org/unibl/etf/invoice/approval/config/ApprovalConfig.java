package org.unibl.etf.invoice.approval.config;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

public class ApprovalConfig {
    private static final String CONFIG_RESOURCE = "approval.properties";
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

    private final String rabbitMqHost;
    private final int rabbitMqPort;
    private final String rabbitMqVirtualHost;
    private final String rabbitMqUsername;
    private final int rabbitMqConnectionTimeoutMs;
    private final int rabbitMqRequestedHeartbeatSeconds;
    private final int rabbitMqConsumerPrefetch;
    private final int rabbitMqConsumerCount;
    private final int rabbitMqPublisherConfirmTimeoutMs;
    private final int rabbitMqShutdownTimeoutMs;
    private final Optional<String> rabbitMqPassword;
    private final BigDecimal approvalAutoThresholdBam;

    public ApprovalConfig() {
        this(System::getenv);
    }

    ApprovalConfig(Function<String, String> environment) {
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
        this.rabbitMqPublisherConfirmTimeoutMs = parsePositiveInt(
                valueFor(properties, RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY),
                RABBITMQ_PUBLISHER_CONFIRM_TIMEOUT_MS_KEY);
        this.rabbitMqShutdownTimeoutMs = parsePositiveInt(
                valueFor(properties, RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY),
                RABBITMQ_SHUTDOWN_TIMEOUT_MS_KEY);
        this.rabbitMqPassword = loadRabbitMqPassword(environment);
        this.approvalAutoThresholdBam = parsePositiveBigDecimal(
                valueFor(properties, APPROVAL_AUTO_THRESHOLD_BAM_KEY),
                APPROVAL_AUTO_THRESHOLD_BAM_KEY);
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

    public int getRabbitMqPublisherConfirmTimeoutMs() {
        return rabbitMqPublisherConfirmTimeoutMs;
    }

    public int getRabbitMqShutdownTimeoutMs() {
        return rabbitMqShutdownTimeoutMs;
    }

    public Optional<String> getRabbitMqPassword() {
        return rabbitMqPassword;
    }

    public BigDecimal getApprovalAutoThresholdBam() {
        return approvalAutoThresholdBam;
    }

    @Override
    public String toString() {
        return "ApprovalConfig{"
                + "rabbitMqHost='" + rabbitMqHost + '\''
                + ", rabbitMqPort=" + rabbitMqPort
                + ", rabbitMqVirtualHost='" + rabbitMqVirtualHost + '\''
                + ", rabbitMqUsername='" + rabbitMqUsername + '\''
                + ", rabbitMqConnectionTimeoutMs=" + rabbitMqConnectionTimeoutMs
                + ", rabbitMqRequestedHeartbeatSeconds=" + rabbitMqRequestedHeartbeatSeconds
                + ", rabbitMqConsumerPrefetch=" + rabbitMqConsumerPrefetch
                + ", rabbitMqConsumerCount=" + rabbitMqConsumerCount
                + ", rabbitMqPublisherConfirmTimeoutMs=" + rabbitMqPublisherConfirmTimeoutMs
                + ", rabbitMqShutdownTimeoutMs=" + rabbitMqShutdownTimeoutMs
                + ", rabbitMqPasswordPresent=" + rabbitMqPassword.isPresent()
                + ", approvalAutoThresholdBam=" + approvalAutoThresholdBam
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
        String text = requireNotBlank(value, key);
        int parsed;
        try {
            parsed = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
        if (parsed < 1 || parsed > 65535) {
            throw new IllegalArgumentException(key + " must be between 1 and 65535");
        }
        return parsed;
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

    private static BigDecimal parsePositiveBigDecimal(String value, String key) {
        String text = requireNotBlank(value, key);
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be a decimal number", e);
        }
        if (parsed.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }
        return parsed;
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
