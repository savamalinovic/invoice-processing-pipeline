package org.unibl.etf.invoice.enrichment.messaging;

import java.io.IOException;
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

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

public class RabbitMqEnrichmentEventPublisher implements EnrichmentEventPublisher {
    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitMqEnrichmentEventPublisher.class);
    private static final String CONNECTION_NAME = "enrichment-service-publisher";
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
    private final String retryDelayQueue;
    private final String retryReadyQueue;
    private final String enrichedRoutingKey;
    private final String retryRoutingKey;
    private final String failedRoutingKey;
    private final String retryReadyRoutingKey;
    private final int publisherConfirmTimeoutMs;
    private final int retryDelayMs;
    private final InvoiceEventJsonCodec jsonCodec;
    private final PublisherConnectionProvider connectionProvider;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile PublisherConnection connection;

    public RabbitMqEnrichmentEventPublisher(EnrichmentConfig config) {
        this(config, new InvoiceEventJsonCodec());
    }

    public RabbitMqEnrichmentEventPublisher(EnrichmentConfig config, InvoiceEventJsonCodec jsonCodec) {
        this(config, jsonCodec, createConnectionProvider(config));
    }

    RabbitMqEnrichmentEventPublisher(
            EnrichmentConfig config,
            InvoiceEventJsonCodec jsonCodec,
            PublisherConnectionProvider connectionProvider) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_DELAY,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY,
                RabbitMqTopology.ROUTING_ENRICHED,
                RabbitMqTopology.ROUTING_RETRY,
                RabbitMqTopology.ROUTING_FAILED,
                RabbitMqTopology.ROUTING_RETRY_READY,
                config.getRabbitMqPublisherConfirmTimeoutMs(),
                config.getRabbitMqRetryDelayMs(),
                jsonCodec,
                connectionProvider);
    }

    RabbitMqEnrichmentEventPublisher(
            EnrichmentConfig config,
            InvoiceEventJsonCodec jsonCodec,
            String exchangeName,
            String retryDelayQueue,
            String retryReadyQueue,
            String enrichedRoutingKey,
            String retryRoutingKey,
            String failedRoutingKey,
            String retryReadyRoutingKey,
            int retryDelayMs) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                exchangeName,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                retryDelayQueue,
                retryReadyQueue,
                enrichedRoutingKey,
                retryRoutingKey,
                failedRoutingKey,
                retryReadyRoutingKey,
                config.getRabbitMqPublisherConfirmTimeoutMs(),
                retryDelayMs,
                jsonCodec,
                createConnectionProvider(config));
    }

    RabbitMqEnrichmentEventPublisher(
            String host,
            int port,
            String virtualHost,
            String exchangeName,
            String exchangeType,
            String retryDelayQueue,
            String retryReadyQueue,
            String enrichedRoutingKey,
            String retryRoutingKey,
            String failedRoutingKey,
            String retryReadyRoutingKey,
            int publisherConfirmTimeoutMs,
            int retryDelayMs,
            InvoiceEventJsonCodec jsonCodec,
            PublisherConnectionProvider connectionProvider) {
        this.host = requireNotBlank(host, "host");
        this.port = requirePort(port);
        this.virtualHost = requireNotBlank(virtualHost, "virtualHost");
        this.exchangeName = requireNotBlank(exchangeName, "exchangeName");
        this.exchangeType = requireNotBlank(exchangeType, "exchangeType");
        this.retryDelayQueue = requireNotBlank(retryDelayQueue, "retryDelayQueue");
        this.retryReadyQueue = requireNotBlank(retryReadyQueue, "retryReadyQueue");
        this.enrichedRoutingKey = requireNotBlank(enrichedRoutingKey, "enrichedRoutingKey");
        this.retryRoutingKey = requireNotBlank(retryRoutingKey, "retryRoutingKey");
        this.failedRoutingKey = requireNotBlank(failedRoutingKey, "failedRoutingKey");
        this.retryReadyRoutingKey = requireNotBlank(retryReadyRoutingKey, "retryReadyRoutingKey");
        this.publisherConfirmTimeoutMs = requirePositive(publisherConfirmTimeoutMs, "publisherConfirmTimeoutMs");
        this.retryDelayMs = requirePositive(retryDelayMs, "retryDelayMs");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider must not be null");
    }

    @Override
    public void start() throws InvoiceEventPublishingException {
        if (closed.get()) {
            throw new InvoiceEventPublishingException("RabbitMQ enrichment publisher is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new InvoiceEventPublishingException("RabbitMQ enrichment publisher has already been started");
        }

        LOGGER.info("RabbitMQ enrichment publisher startup beginning");
        try {
            PublisherConnection createdConnection = connectionProvider.newConnection();
            connection = createdConnection;
            try (PublisherChannel channel = createdConnection.createChannel()) {
                declareRetryTopology(channel);
            }
            LOGGER.info(
                    "RabbitMQ enrichment publisher connection established host={} port={} virtualHost={} exchange={}",
                    host,
                    port,
                    virtualHost,
                    exchangeName);
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOGGER.error(
                    "RabbitMQ enrichment publisher startup failure host={} port={} virtualHost={} exchange={}",
                    host,
                    port,
                    virtualHost,
                    exchangeName,
                    e);
            close();
            throw new InvoiceEventPublishingException("RabbitMQ enrichment publisher startup failed host="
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
    public void publish(String routingKey, InvoiceEvent event) throws InvoiceEventPublishingException {
        PublishContext context = validatePublishRequest(routingKey, event);
        byte[] json = serializeEvent(context);
        AtomicReference<ReturnedMessage> returnedMessage = new AtomicReference<>();

        LOGGER.debug(
                "RabbitMQ enrichment publish beginning messageId={} invoiceId={} routingKey={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey());
        LOGGER.debug(
                "RabbitMQ enrichment event JSON prepared messageId={} invoiceId={} routingKey={} jsonBytes={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey(),
                json.length);

        try (PublisherChannel channel = connection.createChannel()) {
            LOGGER.debug("RabbitMQ enrichment publisher channel created messageId={} routingKey={}",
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
            LOGGER.debug("RabbitMQ enrichment broker confirmation received messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey());
        } catch (TimeoutException e) {
            LOGGER.error("RabbitMQ enrichment publisher confirmation timeout messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ enrichment publish confirmation timed out", e);
        } catch (IOException e) {
            LOGGER.error("RabbitMQ enrichment publication failure messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ enrichment publish failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.error("RabbitMQ enrichment publication interrupted messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ enrichment publish interrupted", e);
        }

        ReturnedMessage returned = returnedMessage.get();
        if (returned != null) {
            LOGGER.warn(
                    "RabbitMQ enrichment mandatory message returned exchange={} routingKey={} replyCode={} replyText={} messageId={}",
                    returned.exchange(),
                    returned.routingKey(),
                    returned.replyCode(),
                    safeMessage(returned.replyText()),
                    context.messageId());
            throw new InvoiceEventPublishingException("RabbitMQ mandatory message returned exchange="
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

        LOGGER.info("RabbitMQ enrichment event publication confirmed messageId={} invoiceId={} routingKey={}",
                context.messageId(),
                context.invoiceId(),
                context.routingKey());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        LOGGER.info("RabbitMQ enrichment publisher shutdown beginning");
        PublisherConnection currentConnection = connection;
        if (currentConnection != null) {
            try {
                currentConnection.close();
            } catch (IOException e) {
                LOGGER.warn("RabbitMQ enrichment publisher cleanup problem message={}",
                        safeMessage(e.getMessage()), e);
            }
        }
        LOGGER.info("RabbitMQ enrichment publisher shutdown completed");
    }

    @Override
    public String toString() {
        return "RabbitMqEnrichmentEventPublisher{"
                + "host='" + host + '\''
                + ", port=" + port
                + ", virtualHost='" + virtualHost + '\''
                + ", exchangeName='" + exchangeName + '\''
                + ", retryDelayQueue='" + retryDelayQueue + '\''
                + ", retryReadyQueue='" + retryReadyQueue + '\''
                + ", enrichedRoutingKey='" + enrichedRoutingKey + '\''
                + ", retryRoutingKey='" + retryRoutingKey + '\''
                + ", failedRoutingKey='" + failedRoutingKey + '\''
                + ", retryReadyRoutingKey='" + retryReadyRoutingKey + '\''
                + ", publisherConfirmTimeoutMs=" + publisherConfirmTimeoutMs
                + ", retryDelayMs=" + retryDelayMs
                + '}';
    }

    private void declareRetryTopology(PublisherChannel channel) throws IOException {
        declareExchange(channel);
        Map<String, Object> retryDelayArguments = Map.of(
                "x-message-ttl", retryDelayMs,
                "x-dead-letter-exchange", exchangeName,
                "x-dead-letter-routing-key", retryReadyRoutingKey);
        LOGGER.debug("RabbitMQ enrichment retry queue arguments queue={} ttlMs={} deadLetterExchange={} deadLetterRoutingKey={}",
                retryDelayQueue,
                retryDelayMs,
                exchangeName,
                retryReadyRoutingKey);
        try {
            channel.queueDeclare(retryDelayQueue, true, false, false, retryDelayArguments);
            channel.queueBind(retryDelayQueue, exchangeName, retryRoutingKey);
            channel.queueDeclare(retryReadyQueue, true, false, false, Collections.emptyMap());
            channel.queueBind(retryReadyQueue, exchangeName, retryReadyRoutingKey);
        } catch (IOException e) {
            LOGGER.warn(
                    "RabbitMQ enrichment retry topology declaration failed queue={} retryDelayMs={} message={}",
                    retryDelayQueue,
                    retryDelayMs,
                    safeMessage(e.getMessage()));
            throw e;
        }
        LOGGER.info(
                "RabbitMQ enrichment retry topology declared exchange={} retryDelayQueue={} retryReadyQueue={}",
                exchangeName,
                retryDelayQueue,
                retryReadyQueue);
    }

    private void declareExchange(PublisherChannel channel) throws IOException {
        channel.exchangeDeclare(exchangeName, exchangeType, true, false, false);
    }

    private PublishContext validatePublishRequest(String routingKey, InvoiceEvent event)
            throws InvoiceEventPublishingException {
        if (closed.get()) {
            throw new InvoiceEventPublishingException("RabbitMQ enrichment publisher is closed");
        }
        if (!started.get()) {
            throw new InvoiceEventPublishingException("RabbitMQ enrichment publisher has not been started");
        }
        validateEvent(routingKey, event);
        return new PublishContext(
                routingKey,
                event,
                event.getMessageId(),
                invoiceId(event),
                event.getEventTimestamp());
    }

    private void validateEvent(String routingKey, InvoiceEvent event) throws InvoiceEventPublishingException {
        if (routingKey == null || routingKey.isBlank()) {
            throw new InvoiceEventPublishingException("RabbitMQ routing key must not be blank");
        }
        if (!enrichedRoutingKey.equals(routingKey)
                && !retryRoutingKey.equals(routingKey)
                && !failedRoutingKey.equals(routingKey)) {
            throw new InvoiceEventPublishingException("Unsupported RabbitMQ routing key " + routingKey);
        }
        if (event == null) {
            throw new InvoiceEventPublishingException("Invoice event must not be null");
        }
        if (event.getMessageId() == null || event.getMessageId().isBlank()) {
            throw new InvoiceEventPublishingException("Invoice event messageId must not be blank");
        }
        if (event.getEventTimestamp() == null || event.getEventTimestamp().isBlank()) {
            throw new InvoiceEventPublishingException("Invoice event timestamp must not be blank");
        }
        if (event.getStatus() == null) {
            throw new InvoiceEventPublishingException("Invoice event status must not be null");
        }
        if (event.getInvoice() == null) {
            throw new InvoiceEventPublishingException("Invoice event invoice must not be null");
        }
        if (event.getRetryCount() < 0) {
            throw new InvoiceEventPublishingException("Invoice event retryCount must not be negative");
        }
        InvoiceStatus expectedStatus = expectedStatusFor(routingKey);
        if (event.getStatus() != expectedStatus) {
            throw new InvoiceEventPublishingException("Invoice event status "
                    + event.getStatus()
                    + " does not match routing key "
                    + routingKey);
        }
        validateStatusSpecificFields(event);
    }

    private void validateStatusSpecificFields(InvoiceEvent event) throws InvoiceEventPublishingException {
        if (event.getStatus() == InvoiceStatus.ENRICHED) {
            Invoice invoice = event.getInvoice();
            if (invoice.getTotalBam() == null) {
                throw new InvoiceEventPublishingException("Enriched invoice totalBam must not be null");
            }
            if (invoice.getRateSource() == null) {
                throw new InvoiceEventPublishingException("Enriched invoice rateSource must not be null");
            }
            return;
        }
        if (event.getStatus() == InvoiceStatus.RETRY || event.getStatus() == InvoiceStatus.FAILED) {
            if (event.getReason() == null || event.getReason().isBlank()) {
                throw new InvoiceEventPublishingException("Invoice event reason must not be blank for "
                        + event.getStatus());
            }
            if (event.getRetryCount() <= 0) {
                throw new InvoiceEventPublishingException("Invoice event retryCount must be greater than zero for "
                        + event.getStatus());
            }
        }
    }

    private InvoiceStatus expectedStatusFor(String routingKey) {
        if (enrichedRoutingKey.equals(routingKey)) {
            return InvoiceStatus.ENRICHED;
        }
        if (retryRoutingKey.equals(routingKey)) {
            return InvoiceStatus.RETRY;
        }
        return InvoiceStatus.FAILED;
    }

    private byte[] serializeEvent(PublishContext context) throws InvoiceEventPublishingException {
        try {
            return jsonCodec.serialize(context.event());
        } catch (InvoiceEventJsonException e) {
            LOGGER.error("RabbitMQ enrichment serialization failure messageId={} invoiceId={} routingKey={}",
                    context.messageId(),
                    context.invoiceId(),
                    context.routingKey(),
                    e);
            throw publicationException(context, "RabbitMQ enrichment event JSON serialization failed", e);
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

    private static PublisherConnectionProvider createConnectionProvider(EnrichmentConfig config) {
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

    private static InvoiceEventPublishingException publicationException(
            PublishContext context,
            String message,
            Exception e) {
        return new InvoiceEventPublishingException(message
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

        void queueDeclare(
                String queueName,
                boolean durable,
                boolean exclusive,
                boolean autoDelete,
                Map<String, Object> arguments) throws IOException;

        void queueBind(String queueName, String exchangeName, String routingKey) throws IOException;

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
        public void queueDeclare(
                String queueName,
                boolean durable,
                boolean exclusive,
                boolean autoDelete,
                Map<String, Object> arguments) throws IOException {
            channel.queueDeclare(queueName, durable, exclusive, autoDelete, arguments);
        }

        @Override
        public void queueBind(String queueName, String exchangeName, String routingKey) throws IOException {
            channel.queueBind(queueName, exchangeName, routingKey);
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
