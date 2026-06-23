package org.unibl.etf.invoice.approval.messaging;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Date;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import org.unibl.etf.invoice.approval.config.ApprovalConfig;
import org.unibl.etf.invoice.approval.processing.ApprovalEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;
import org.unibl.etf.invoice.common.model.Invoice;

public class RabbitMqApprovalEventPublisher implements ApprovalEventPublisher {
    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitMqApprovalEventPublisher.class);
    private static final String CONNECTION_NAME = "approval-service-publisher";
    private static final String JSON_CONTENT_TYPE = "application/json";
    private static final String UTF_8_CONTENT_ENCODING = "UTF-8";
    private static final String RETRY_COUNT_HEADER = "retry-count";
    private static final int PERSISTENT_DELIVERY_MODE = 2;
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final String host;
    private final int port;
    private final String virtualHost;
    private final String exchangeName;
    private final String exchangeType;
    private final String approvedRoutingKey;
    private final String pendingApprovalRoutingKey;
    private final int publisherConfirmTimeoutMs;
    private final InvoiceEventJsonCodec jsonCodec;
    private final PublisherConnectionProvider connectionProvider;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile PublisherConnection connection;

    public RabbitMqApprovalEventPublisher(ApprovalConfig config, InvoiceEventJsonCodec jsonCodec) {
        this(config, jsonCodec, createConnectionProvider(config));
    }

    RabbitMqApprovalEventPublisher(
            ApprovalConfig config,
            InvoiceEventJsonCodec jsonCodec,
            PublisherConnectionProvider connectionProvider) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.ROUTING_APPROVED,
                RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                config.getRabbitMqPublisherConfirmTimeoutMs(),
                jsonCodec,
                connectionProvider);
    }

    RabbitMqApprovalEventPublisher(
            String host,
            int port,
            String virtualHost,
            String exchangeName,
            String exchangeType,
            String approvedRoutingKey,
            String pendingApprovalRoutingKey,
            int publisherConfirmTimeoutMs,
            InvoiceEventJsonCodec jsonCodec,
            PublisherConnectionProvider connectionProvider) {
        this.host = requireNotBlank(host, "host");
        this.port = requirePort(port);
        this.virtualHost = requireNotBlank(virtualHost, "virtualHost");
        this.exchangeName = requireNotBlank(exchangeName, "exchangeName");
        this.exchangeType = requireNotBlank(exchangeType, "exchangeType");
        this.approvedRoutingKey = requireNotBlank(approvedRoutingKey, "approvedRoutingKey");
        this.pendingApprovalRoutingKey = requireNotBlank(pendingApprovalRoutingKey, "pendingApprovalRoutingKey");
        this.publisherConfirmTimeoutMs = requirePositive(publisherConfirmTimeoutMs, "publisherConfirmTimeoutMs");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider must not be null");
    }

    @Override
    public void start() throws ApprovalEventPublishingException {
        if (closed.get()) {
            throw new ApprovalEventPublishingException("RabbitMQ approval publisher is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new ApprovalEventPublishingException("RabbitMQ approval publisher has already been started");
        }

        LOGGER.info("RabbitMQ approval publisher startup beginning");
        try {
            connection = connectionProvider.newConnection();
            LOGGER.info("RabbitMQ approval publisher connection established host={} port={} virtualHost={} exchange={}",
                    host,
                    port,
                    virtualHost,
                    exchangeName);
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOGGER.error("RabbitMQ approval publisher startup failure host={} port={} virtualHost={} exchange={}",
                    host,
                    port,
                    virtualHost,
                    exchangeName,
                    e);
            close();
            throw new ApprovalEventPublishingException("RabbitMQ approval publisher startup failed host="
                    + host
                    + " port="
                    + port
                    + " virtualHost="
                    + virtualHost
                    + " exchange="
                    + exchangeName, e);
        }
    }

    @Override
    public void publish(String routingKey, InvoiceEvent event) throws ApprovalEventPublishingException {
        PublishContext context = validatePublishRequest(routingKey, event);
        byte[] json = serializeEvent(context);
        AtomicReference<ReturnedMessage> returnedMessage = new AtomicReference<>();

        LOGGER.debug("RabbitMQ approval event JSON prepared messageId={} invoiceId={} routingKey={} jsonBytes={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey(),
                json.length);

        try (PublisherChannel channel = connection.createChannel()) {
            LOGGER.debug("RabbitMQ approval publisher channel created messageId={} routingKey={}",
                    context.messageId(),
                    context.routingKey());
            channel.exchangeDeclare(exchangeName, exchangeType, true, false, false);
            channel.confirmSelect();
            channel.addReturnListener(returnedMessage::set);
            channel.basicPublish(exchangeName, context.routingKey(), true, propertiesFor(context), json);
            channel.waitForConfirmsOrDie(publisherConfirmTimeoutMs);
            LOGGER.debug("RabbitMQ approval publisher confirmation received messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey());
        } catch (TimeoutException e) {
            LOGGER.error("RabbitMQ approval publisher confirmation timeout messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ approval publish confirmation timed out", e);
        } catch (IOException e) {
            LOGGER.error("RabbitMQ approval publication failure messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ approval publish failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.error("RabbitMQ approval publication interrupted messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ approval publish interrupted", e);
        }

        ReturnedMessage returned = returnedMessage.get();
        if (returned != null) {
            LOGGER.warn("RabbitMQ approval mandatory message returned exchange={} routingKey={} replyCode={} replyText={} messageId={}",
                    returned.exchange(),
                    returned.routingKey(),
                    returned.replyCode(),
                    safeMessage(returned.replyText()),
                    context.messageId());
            throw new ApprovalEventPublishingException("RabbitMQ mandatory message returned exchange="
                    + returned.exchange()
                    + " routingKey="
                    + returned.routingKey()
                    + " replyCode="
                    + returned.replyCode()
                    + " replyText="
                    + safeMessage(returned.replyText())
                    + " messageId="
                    + context.messageId());
        }

        LOGGER.info("RabbitMQ approval event publication confirmed messageId={} invoiceId={} routingKey={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        LOGGER.info("RabbitMQ approval publisher shutdown beginning");
        PublisherConnection currentConnection = connection;
        if (currentConnection != null) {
            try {
                currentConnection.close();
            } catch (IOException e) {
                LOGGER.warn("RabbitMQ approval publisher cleanup problem message={}", safeMessage(e.getMessage()), e);
            }
        }
        LOGGER.info("RabbitMQ approval publisher shutdown completed");
    }

    @Override
    public String toString() {
        return "RabbitMqApprovalEventPublisher{"
                + "host='" + host + '\''
                + ", port=" + port
                + ", virtualHost='" + virtualHost + '\''
                + ", exchangeName='" + exchangeName + '\''
                + ", approvedRoutingKey='" + approvedRoutingKey + '\''
                + ", pendingApprovalRoutingKey='" + pendingApprovalRoutingKey + '\''
                + ", publisherConfirmTimeoutMs=" + publisherConfirmTimeoutMs
                + '}';
    }

    private PublishContext validatePublishRequest(String routingKey, InvoiceEvent event)
            throws ApprovalEventPublishingException {
        if (closed.get()) {
            throw new ApprovalEventPublishingException("RabbitMQ approval publisher is closed");
        }
        if (!started.get()) {
            throw new ApprovalEventPublishingException("RabbitMQ approval publisher has not been started");
        }
        validateEvent(routingKey, event);
        return new PublishContext(routingKey, event, event.getMessageId(), invoiceId(event), event.getEventTimestamp());
    }

    private void validateEvent(String routingKey, InvoiceEvent event) throws ApprovalEventPublishingException {
        if (routingKey == null || routingKey.isBlank()) {
            throw new ApprovalEventPublishingException("RabbitMQ routing key must not be blank");
        }
        if (!approvedRoutingKey.equals(routingKey) && !pendingApprovalRoutingKey.equals(routingKey)) {
            throw new ApprovalEventPublishingException("Unsupported RabbitMQ routing key " + routingKey);
        }
        if (event == null) {
            throw new ApprovalEventPublishingException("Invoice event must not be null");
        }
        if (event.getMessageId() == null || event.getMessageId().isBlank()) {
            throw new ApprovalEventPublishingException("Invoice event messageId must not be blank");
        }
        if (event.getEventTimestamp() == null || event.getEventTimestamp().isBlank()) {
            throw new ApprovalEventPublishingException("Invoice event timestamp must not be blank");
        }
        InvoiceStatus expectedStatus = expectedStatusFor(routingKey);
        if (event.getStatus() != expectedStatus) {
            throw new ApprovalEventPublishingException("Invoice event status "
                    + event.getStatus()
                    + " does not match routing key "
                    + routingKey);
        }
        validateInvoice(event.getInvoice());
        if (event.getRetryCount() < 0) {
            throw new ApprovalEventPublishingException("Invoice event retryCount must not be negative");
        }
        if (event.getStatus() == InvoiceStatus.APPROVED
                && !ApprovalEventFactory.REASON_AUTO_APPROVED.equals(event.getReason())) {
            throw new ApprovalEventPublishingException("Approved event reason must be "
                    + ApprovalEventFactory.REASON_AUTO_APPROVED);
        }
        if (event.getStatus() == InvoiceStatus.PENDING_APPROVAL
                && !ApprovalEventFactory.REASON_MANUAL_APPROVAL_REQUIRED.equals(event.getReason())) {
            throw new ApprovalEventPublishingException("Pending approval event reason must be "
                    + ApprovalEventFactory.REASON_MANUAL_APPROVAL_REQUIRED);
        }
    }

    private static void validateInvoice(Invoice invoice) throws ApprovalEventPublishingException {
        if (invoice == null) {
            throw new ApprovalEventPublishingException("Invoice event invoice must not be null");
        }
        if (invoice.getId() == null || invoice.getId().isBlank()) {
            throw new ApprovalEventPublishingException("Invoice ID must not be blank");
        }
        if (invoice.getTotalBam() == null) {
            throw new ApprovalEventPublishingException("Invoice totalBam must not be null");
        }
        if (invoice.getTotalBam().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApprovalEventPublishingException("Invoice totalBam must be greater than zero");
        }
        if (invoice.getRateSource() == null) {
            throw new ApprovalEventPublishingException("Invoice rateSource must not be null");
        }
    }

    private InvoiceStatus expectedStatusFor(String routingKey) {
        if (approvedRoutingKey.equals(routingKey)) {
            return InvoiceStatus.APPROVED;
        }
        return InvoiceStatus.PENDING_APPROVAL;
    }

    private byte[] serializeEvent(PublishContext context) throws ApprovalEventPublishingException {
        try {
            return jsonCodec.serialize(context.event());
        } catch (InvoiceEventJsonException e) {
            LOGGER.error("RabbitMQ approval serialization failure messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ approval event JSON serialization failed", e);
        }
    }

    private AMQP.BasicProperties propertiesFor(PublishContext context) {
        AMQP.BasicProperties.Builder builder = new AMQP.BasicProperties.Builder()
                .deliveryMode(PERSISTENT_DELIVERY_MODE)
                .contentType(JSON_CONTENT_TYPE)
                .contentEncoding(UTF_8_CONTENT_ENCODING)
                .messageId(context.messageId())
                .type(context.routingKey())
                .headers(Map.of(RETRY_COUNT_HEADER, context.event().getRetryCount()));
        timestampFrom(context.eventTimestamp()).ifPresent(builder::timestamp);
        return builder.build();
    }

    private static PublisherConnectionProvider createConnectionProvider(ApprovalConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        ConnectionFactory connectionFactory = new ConnectionFactory();
        connectionFactory.setHost(config.getRabbitMqHost());
        connectionFactory.setPort(config.getRabbitMqPort());
        connectionFactory.setVirtualHost(config.getRabbitMqVirtualHost());
        connectionFactory.setUsername(config.getRabbitMqUsername());
        config.getRabbitMqPassword().ifPresent(connectionFactory::setPassword);
        connectionFactory.setConnectionTimeout(config.getRabbitMqConnectionTimeoutMs());
        connectionFactory.setRequestedHeartbeat(config.getRabbitMqRequestedHeartbeatSeconds());
        connectionFactory.setAutomaticRecoveryEnabled(true);
        connectionFactory.setTopologyRecoveryEnabled(true);
        return () -> new NativePublisherConnection(connectionFactory.newConnection(CONNECTION_NAME));
    }

    private static Optional<Date> timestampFrom(String eventTimestamp) {
        try {
            return Optional.of(Date.from(Instant.parse(eventTimestamp)));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static ApprovalEventPublishingException publicationException(
            PublishContext context,
            String message,
            Exception e) {
        return new ApprovalEventPublishingException(message
                + " messageId="
                + context.messageId()
                + " invoiceId="
                + context.invoiceId()
                + " routingKey="
                + context.routingKey(), e);
    }

    private static String invoiceId(InvoiceEvent event) {
        if (event == null || event.getInvoice() == null) {
            return null;
        }
        return event.getInvoice().getId();
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static int requirePort(int port) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
        return port;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }

    private static String safeMessage(String message) {
        if (message == null) {
            return "<none>";
        }
        String normalized = message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (normalized.length() <= MAX_SAFE_MESSAGE_LENGTH) {
            return normalized;
        }
        return normalized.substring(0, MAX_SAFE_MESSAGE_LENGTH) + "...";
    }

    record ReturnedMessage(int replyCode, String replyText, String exchange, String routingKey) {
    }

    record PublishContext(
            String routingKey,
            InvoiceEvent event,
            String messageId,
            String invoiceId,
            String eventTimestamp) {
    }

    @FunctionalInterface
    interface PublisherConnectionProvider {
        PublisherConnection newConnection() throws IOException, TimeoutException;
    }

    interface PublisherConnection {
        PublisherChannel createChannel() throws IOException;

        void close() throws IOException;
    }

    interface PublisherChannel extends AutoCloseable {
        void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) throws IOException;

        void confirmSelect() throws IOException;

        void addReturnListener(Consumer<ReturnedMessage> callback);

        void basicPublish(
                String exchangeName,
                String routingKey,
                boolean mandatory,
                AMQP.BasicProperties properties,
                byte[] body) throws IOException;

        void waitForConfirmsOrDie(long timeoutMs) throws IOException, InterruptedException, TimeoutException;

        @Override
        void close() throws IOException;
    }

    private static final class NativePublisherConnection implements PublisherConnection {
        private final Connection connection;

        private NativePublisherConnection(Connection connection) {
            this.connection = connection;
        }

        @Override
        public PublisherChannel createChannel() throws IOException {
            return new NativePublisherChannel(connection.createChannel());
        }

        @Override
        public void close() throws IOException {
            connection.close();
        }
    }

    private static final class NativePublisherChannel implements PublisherChannel {
        private final Channel channel;

        private NativePublisherChannel(Channel channel) {
            this.channel = channel;
        }

        @Override
        public void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) throws IOException {
            channel.exchangeDeclare(exchangeName, exchangeType, durable, autoDelete, internal, Collections.emptyMap());
        }

        @Override
        public void confirmSelect() throws IOException {
            channel.confirmSelect();
        }

        @Override
        public void addReturnListener(Consumer<ReturnedMessage> callback) {
            channel.addReturnListener(returned -> callback.accept(new ReturnedMessage(
                    returned.getReplyCode(),
                    returned.getReplyText(),
                    returned.getExchange(),
                    returned.getRoutingKey())));
        }

        @Override
        public void basicPublish(
                String exchangeName,
                String routingKey,
                boolean mandatory,
                AMQP.BasicProperties properties,
                byte[] body) throws IOException {
            channel.basicPublish(exchangeName, routingKey, mandatory, properties, body);
        }

        @Override
        public void waitForConfirmsOrDie(long timeoutMs) throws IOException, InterruptedException, TimeoutException {
            channel.waitForConfirmsOrDie(timeoutMs);
        }

        @Override
        public void close() throws IOException {
            try {
                channel.close();
            } catch (TimeoutException e) {
                throw new IOException("Timed out while closing RabbitMQ channel", e);
            }
        }
    }
}
