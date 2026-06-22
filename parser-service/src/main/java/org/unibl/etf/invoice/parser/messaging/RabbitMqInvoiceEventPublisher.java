package org.unibl.etf.invoice.parser.messaging;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Date;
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

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;
import org.unibl.etf.invoice.parser.config.ParserConfig;

public class RabbitMqInvoiceEventPublisher implements InvoiceEventPublisher {
    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitMqInvoiceEventPublisher.class);
    private static final String CONNECTION_NAME = "parser-service-publisher";
    private static final String JSON_CONTENT_TYPE = "application/json";
    private static final String UTF_8_CONTENT_ENCODING = "UTF-8";
    private static final int PERSISTENT_DELIVERY_MODE = 2;
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final String host;
    private final int port;
    private final String virtualHost;
    private final String exchangeName;
    private final String exchangeType;
    private final int publisherConfirmTimeoutMs;
    private final InvoiceEventJsonCodec jsonCodec;
    private final PublisherConnectionProvider connectionProvider;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile PublisherConnection connection;

    public RabbitMqInvoiceEventPublisher(ParserConfig config) {
        this(config, new InvoiceEventJsonCodec());
    }

    public RabbitMqInvoiceEventPublisher(ParserConfig config, InvoiceEventJsonCodec jsonCodec) {
        this(config, jsonCodec, RabbitMqTopology.EVENTS_EXCHANGE);
    }

    RabbitMqInvoiceEventPublisher(ParserConfig config, String exchangeName) {
        this(config, new InvoiceEventJsonCodec(), exchangeName);
    }

    RabbitMqInvoiceEventPublisher(ParserConfig config, InvoiceEventJsonCodec jsonCodec, String exchangeName) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                exchangeName,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                config.getRabbitMqPublisherConfirmTimeoutMs(),
                jsonCodec,
                createConnectionProvider(config));
    }

    RabbitMqInvoiceEventPublisher(
            String host,
            int port,
            String virtualHost,
            String exchangeName,
            String exchangeType,
            int publisherConfirmTimeoutMs,
            InvoiceEventJsonCodec jsonCodec,
            PublisherConnectionProvider connectionProvider) {
        this.host = requireNotBlank(host, "host");
        this.port = requirePort(port);
        this.virtualHost = requireNotBlank(virtualHost, "virtualHost");
        this.exchangeName = requireNotBlank(exchangeName, "exchangeName");
        this.exchangeType = requireNotBlank(exchangeType, "exchangeType");
        if (publisherConfirmTimeoutMs <= 0) {
            throw new IllegalArgumentException("publisherConfirmTimeoutMs must be greater than zero");
        }
        this.publisherConfirmTimeoutMs = publisherConfirmTimeoutMs;
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider must not be null");
    }

    @Override
    public void start() throws InvoicePublishingException {
        if (closed.get()) {
            throw new InvoicePublishingException("RabbitMQ publisher is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new InvoicePublishingException("RabbitMQ publisher has already been started");
        }

        LOGGER.info("RabbitMQ publisher startup beginning");
        try {
            PublisherConnection createdConnection = connectionProvider.newConnection();
            connection = createdConnection;
            try (PublisherChannel channel = createdConnection.createChannel()) {
                declareExchange(channel);
            }
            LOGGER.info(
                    "RabbitMQ publisher connected host={} port={} virtualHost={} exchange={}",
                    host,
                    port,
                    virtualHost,
                    exchangeName);
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOGGER.error(
                    "RabbitMQ publisher startup failure host={} port={} virtualHost={} exchange={}",
                    host,
                    port,
                    virtualHost,
                    exchangeName,
                    e);
            close();
            throw new InvoicePublishingException("RabbitMQ publisher startup failed host="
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
    public void publish(String routingKey, InvoiceEvent event) throws InvoicePublishingException {
        PublishContext context = validatePublishRequest(routingKey, event);
        byte[] json = serializeEvent(context);
        AtomicReference<ReturnedMessage> returnedMessage = new AtomicReference<>();

        LOGGER.debug(
                "RabbitMQ publish beginning messageId={} invoiceId={} routingKey={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey());
        LOGGER.debug(
                "RabbitMQ invoice event JSON prepared messageId={} invoiceId={} routingKey={} jsonBytes={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey(),
                json.length);

        try (PublisherChannel channel = connection.createChannel()) {
            LOGGER.debug("RabbitMQ publisher channel created messageId={} routingKey={}",
                    context.messageId(),
                    context.routingKey());
            declareExchange(channel);
            channel.confirmSelect();
            channel.addReturnListener(returnedMessage::set);
            channel.basicPublish(
                    exchangeName,
                    context.routingKey(),
                    true,
                    propertiesFor(context),
                    json);
            channel.waitForConfirmsOrDie(publisherConfirmTimeoutMs);
            LOGGER.debug("RabbitMQ broker confirmation received messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey());
        } catch (IOException | TimeoutException e) {
            logPublishFailure(context, e);
            throw new InvoicePublishingException("RabbitMQ publish failed messageId="
                    + context.messageId()
                    + " invoiceId="
                    + context.invoiceId()
                    + " routingKey="
                    + context.routingKey(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logPublishFailure(context, e);
            throw new InvoicePublishingException("RabbitMQ publish interrupted messageId="
                    + context.messageId()
                    + " invoiceId="
                    + context.invoiceId()
                    + " routingKey="
                    + context.routingKey(), e);
        }

        ReturnedMessage returned = returnedMessage.get();
        if (returned != null) {
            LOGGER.warn(
                    "RabbitMQ mandatory message returned exchange={} routingKey={} replyText={}",
                    returned.exchange(),
                    returned.routingKey(),
                    safeMessage(returned.replyText()));
            throw new InvoicePublishingException("RabbitMQ mandatory message returned exchange="
                    + returned.exchange()
                    + " routingKey="
                    + returned.routingKey()
                    + " replyText="
                    + safeMessage(returned.replyText()));
        }

        LOGGER.info("RabbitMQ event successfully confirmed messageId={} invoiceId={} routingKey={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        LOGGER.info("RabbitMQ publisher shutdown beginning");
        PublisherConnection currentConnection = connection;
        if (currentConnection != null) {
            try {
                currentConnection.close();
            } catch (IOException e) {
                LOGGER.warn("RabbitMQ publisher close cleanup issue message={}", safeMessage(e.getMessage()));
            }
        }
        LOGGER.info("RabbitMQ publisher shutdown completed");
    }

    private PublishContext validatePublishRequest(String routingKey, InvoiceEvent event)
            throws InvoicePublishingException {
        if (closed.get()) {
            throw new InvoicePublishingException("RabbitMQ publisher is closed");
        }
        if (!started.get()) {
            throw new InvoicePublishingException("RabbitMQ publisher has not been started");
        }
        if (routingKey == null || routingKey.isBlank()) {
            throw new InvoicePublishingException("RabbitMQ routing key must not be blank");
        }
        if (!RabbitMqTopology.ROUTING_VALIDATED.equals(routingKey)
                && !RabbitMqTopology.ROUTING_REJECTED.equals(routingKey)) {
            throw new InvoicePublishingException("Unsupported RabbitMQ routing key " + routingKey);
        }
        if (event == null) {
            throw new InvoicePublishingException("Invoice event must not be null");
        }
        InvoiceStatus expectedStatus = expectedStatusFor(routingKey);
        if (event.getStatus() != expectedStatus) {
            throw new InvoicePublishingException("Invoice event status "
                    + event.getStatus()
                    + " does not match routing key "
                    + routingKey);
        }
        if (event.getMessageId() == null || event.getMessageId().isBlank()) {
            throw new InvoicePublishingException("Invoice event messageId must not be blank");
        }
        if (event.getEventTimestamp() == null || event.getEventTimestamp().isBlank()) {
            throw new InvoicePublishingException("Invoice event timestamp must not be blank");
        }
        if (event.getInvoice() == null) {
            throw new InvoicePublishingException("Invoice event invoice must not be null");
        }

        return new PublishContext(
                routingKey,
                event,
                event.getMessageId(),
                event.getInvoice().getId(),
                event.getEventTimestamp());
    }

    private byte[] serializeEvent(PublishContext context) throws InvoicePublishingException {
        try {
            return jsonCodec.serialize(context.event());
        } catch (InvoiceEventJsonException e) {
            logPublishFailure(context, e);
            throw new InvoicePublishingException("RabbitMQ event JSON serialization failed messageId="
                    + context.messageId()
                    + " invoiceId="
                    + context.invoiceId()
                    + " routingKey="
                    + context.routingKey(), e);
        }
    }

    private void declareExchange(PublisherChannel channel) throws IOException {
        channel.exchangeDeclare(exchangeName, exchangeType, true, false, false);
    }

    private AMQP.BasicProperties propertiesFor(PublishContext context) {
        AMQP.BasicProperties.Builder builder = new AMQP.BasicProperties.Builder()
                .deliveryMode(PERSISTENT_DELIVERY_MODE)
                .contentType(JSON_CONTENT_TYPE)
                .contentEncoding(UTF_8_CONTENT_ENCODING)
                .messageId(context.messageId())
                .type(context.routingKey());
        timestampFrom(context.eventTimestamp()).ifPresent(builder::timestamp);
        return builder.build();
    }

    private void logPublishFailure(PublishContext context, Exception e) {
        LOGGER.error(
                "RabbitMQ publication failure messageId={} invoiceId={} routingKey={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey(),
                e);
    }

    private static PublisherConnectionProvider createConnectionProvider(ParserConfig config) {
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

    private static InvoiceStatus expectedStatusFor(String routingKey) {
        if (RabbitMqTopology.ROUTING_VALIDATED.equals(routingKey)) {
            return InvoiceStatus.VALIDATED;
        }
        return InvoiceStatus.REJECTED;
    }

    private static Optional<Date> timestampFrom(String eventTimestamp) {
        try {
            return Optional.of(Date.from(Instant.parse(eventTimestamp)));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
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
