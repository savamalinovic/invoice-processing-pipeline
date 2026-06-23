package org.unibl.etf.invoice.aggregator.messaging;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import org.unibl.etf.invoice.aggregator.config.AggregatorConfig;
import org.unibl.etf.invoice.aggregator.processing.AggregationOutcome;
import org.unibl.etf.invoice.aggregator.processing.AggregationResult;
import org.unibl.etf.invoice.aggregator.processing.AggregatorEventProcessingException;
import org.unibl.etf.invoice.aggregator.processing.AggregatorEventProcessor;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;

public class RabbitMqAggregatorEventConsumer implements AggregatorEventConsumer {
    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitMqAggregatorEventConsumer.class);
    private static final String CONNECTION_NAME = "aggregator-service-consumer";
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final String host;
    private final int port;
    private final String virtualHost;
    private final String exchangeName;
    private final String exchangeType;
    private final String queueName;
    private final int prefetch;
    private final int consumerCount;
    private final int shutdownTimeoutMs;
    private final InvoiceEventJsonCodec jsonCodec;
    private final AggregatorRoutingPolicy routingPolicy;
    private final AggregatorEventProcessor processor;
    private final ConsumerConnectionProvider connectionProvider;
    private final List<ConsumerRegistration> registrations = new ArrayList<>();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile ConsumerConnection connection;

    public RabbitMqAggregatorEventConsumer(
            AggregatorConfig config,
            InvoiceEventJsonCodec jsonCodec,
            AggregatorRoutingPolicy routingPolicy,
            AggregatorEventProcessor processor) {
        this(config, jsonCodec, routingPolicy, processor, createConnectionProvider(config));
    }

    RabbitMqAggregatorEventConsumer(
            AggregatorConfig config,
            InvoiceEventJsonCodec jsonCodec,
            AggregatorRoutingPolicy routingPolicy,
            AggregatorEventProcessor processor,
            ConsumerConnectionProvider connectionProvider) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_AGGREGATOR_EVENTS,
                config.getRabbitMqConsumerPrefetch(),
                config.getRabbitMqConsumerCount(),
                config.getRabbitMqShutdownTimeoutMs(),
                jsonCodec,
                routingPolicy,
                processor,
                connectionProvider);
    }

    RabbitMqAggregatorEventConsumer(
            String host,
            int port,
            String virtualHost,
            String exchangeName,
            String exchangeType,
            String queueName,
            int prefetch,
            int consumerCount,
            int shutdownTimeoutMs,
            InvoiceEventJsonCodec jsonCodec,
            AggregatorRoutingPolicy routingPolicy,
            AggregatorEventProcessor processor,
            ConsumerConnectionProvider connectionProvider) {
        this.host = requireNotBlank(host, "host");
        this.port = requirePort(port);
        this.virtualHost = requireNotBlank(virtualHost, "virtualHost");
        this.exchangeName = requireNotBlank(exchangeName, "exchangeName");
        this.exchangeType = requireNotBlank(exchangeType, "exchangeType");
        this.queueName = requireNotBlank(queueName, "queueName");
        this.prefetch = requirePositive(prefetch, "prefetch");
        this.consumerCount = requirePositive(consumerCount, "consumerCount");
        this.shutdownTimeoutMs = requirePositive(shutdownTimeoutMs, "shutdownTimeoutMs");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.routingPolicy = Objects.requireNonNull(routingPolicy, "routingPolicy must not be null");
        this.processor = Objects.requireNonNull(processor, "processor must not be null");
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider must not be null");
    }

    @Override
    public void start() throws AggregatorConsumerException {
        if (closed.get()) {
            throw new AggregatorConsumerException("RabbitMQ aggregator event consumer is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new AggregatorConsumerException("RabbitMQ aggregator event consumer has already been started");
        }

        LOGGER.info("Aggregator RabbitMQ consumer startup beginning queue={} consumerCount={} prefetch={}",
                queueName,
                consumerCount,
                prefetch);
        try {
            ConsumerConnection createdConnection = connectionProvider.newConnection();
            connection = createdConnection;
            LOGGER.info("Aggregator RabbitMQ connection established host={} port={} virtualHost={} queue={}",
                    host,
                    port,
                    virtualHost,
                    queueName);

            ConsumerChannel setupChannel = createdConnection.createChannel();
            try {
                declareTopology(setupChannel);
            } finally {
                closeSetupChannel(setupChannel);
            }

            for (int i = 0; i < consumerCount; i++) {
                ConsumerChannel channel = createdConnection.createChannel();
                channel.basicQos(prefetch);
                String consumerTag = channel.basicConsume(
                        queueName,
                        false,
                        delivery -> processDelivery(channel, delivery),
                        tag -> LOGGER.warn("Aggregator RabbitMQ consumer cancellation initiated by broker consumerTag={}",
                                tag));
                registrations.add(new ConsumerRegistration(channel, consumerTag));
                LOGGER.info("Aggregator RabbitMQ consumer registered queue={} consumerTag={}", queueName, consumerTag);
                LOGGER.debug("Aggregator RabbitMQ active consumer count={}", registrations.size());
            }
            LOGGER.info("Aggregator RabbitMQ consumer startup completed queue={} consumerCount={}",
                    queueName,
                    registrations.size());
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOGGER.error("Aggregator RabbitMQ consumer startup failure host={} port={} virtualHost={} queue={}",
                    host,
                    port,
                    virtualHost,
                    queueName,
                    e);
            close();
            throw new AggregatorConsumerException("RabbitMQ aggregator event consumer startup failed host="
                    + host
                    + " port="
                    + port
                    + " virtualHost="
                    + virtualHost
                    + " queue="
                    + queueName, e);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        LOGGER.info("Aggregator RabbitMQ consumer shutdown beginning queue={}", queueName);
        List<ConsumerRegistration> snapshot = new ArrayList<>(registrations);
        Collections.reverse(snapshot);
        for (ConsumerRegistration registration : snapshot) {
            closeRegistration(registration);
        }
        registrations.clear();

        ConsumerConnection currentConnection = connection;
        if (currentConnection != null) {
            try {
                currentConnection.close(shutdownTimeoutMs);
            } catch (IOException e) {
                LOGGER.error("Aggregator RabbitMQ connection shutdown cleanup failure message={}",
                        safeMessage(e.getMessage()),
                        e);
            }
        }
        LOGGER.info("Aggregator RabbitMQ consumer shutdown completed queue={}", queueName);
    }

    @Override
    public String toString() {
        return "RabbitMqAggregatorEventConsumer{"
                + "host='" + host + '\''
                + ", port=" + port
                + ", virtualHost='" + virtualHost + '\''
                + ", exchangeName='" + exchangeName + '\''
                + ", queueName='" + queueName + '\''
                + ", prefetch=" + prefetch
                + ", consumerCount=" + consumerCount
                + ", shutdownTimeoutMs=" + shutdownTimeoutMs
                + '}';
    }

    private void declareTopology(ConsumerChannel channel) throws IOException {
        channel.exchangeDeclare(exchangeName, exchangeType, true, false, false);
        channel.queueDeclare(queueName, true, false, false);
        for (String routingKey : routingPolicy.supportedRoutingKeys()) {
            channel.queueBind(queueName, exchangeName, routingKey);
        }
        LOGGER.info("Aggregator RabbitMQ queue and bindings declared exchange={} queue={} routingKeys={}",
                exchangeName,
                queueName,
                routingPolicy.supportedRoutingKeys());
        LOGGER.info("Aggregator queue {} is a durable sink for lifecycle output routes", queueName);
    }

    private void processDelivery(ConsumerChannel channel, ConsumerDelivery delivery) throws IOException {
        String routingKey = delivery.routingKey();
        long deliveryTag = delivery.deliveryTag();
        int bodyLength = delivery.body() == null ? 0 : delivery.body().length;

        LOGGER.debug("Aggregator RabbitMQ delivery received routingKey={} deliveryTag={} redelivered={}",
                routingKey,
                deliveryTag,
                delivery.redelivered());
        LOGGER.debug("Aggregator RabbitMQ delivery body size deliveryTag={} bodyBytes={}", deliveryTag, bodyLength);

        InvoiceStatus expectedStatus = routingPolicy.expectedStatus(routingKey).orElse(null);
        LOGGER.debug("Aggregator RabbitMQ expected routing status routingKey={} expectedStatus={}",
                routingKey,
                expectedStatus);
        if (expectedStatus == null) {
            LOGGER.warn("Aggregator RabbitMQ unsupported routing key routingKey={} deliveryTag={}",
                    routingKey,
                    deliveryTag);
            reject(channel, deliveryTag, "unsupported routing key");
            return;
        }

        InvoiceEvent event;
        try {
            event = jsonCodec.deserialize(delivery.body());
        } catch (InvoiceEventJsonException e) {
            LOGGER.warn("Aggregator RabbitMQ malformed JSON routingKey={} bodyBytes={} reason={}",
                    routingKey,
                    bodyLength,
                    safeMessage(e.getMessage()));
            reject(channel, deliveryTag, "malformed JSON");
            return;
        }

        String messageId = event.getMessageId();
        String invoiceId = invoiceId(event);
        if (!validateEnvelope(event, expectedStatus, routingKey, deliveryTag)) {
            reject(channel, deliveryTag, "invalid event envelope");
            return;
        }

        try {
            LOGGER.debug("Aggregator repository processing started messageId={} invoiceId={} status={}",
                    messageId,
                    invoiceId,
                    event.getStatus());
            AggregationResult result = processor.process(event);
            ack(channel, deliveryTag, messageId, invoiceId);
            logProcessed(event, result.getOutcome());
        } catch (AggregatorEventProcessingException e) {
            if (e.shouldRequeue()) {
                LOGGER.warn("Aggregator repository temporary failure causing requeue messageId={} invoiceId={} reason={}",
                        messageId,
                        invoiceId,
                        safeMessage(e.getMessage()));
                LOGGER.error("Aggregator Redis processing failure messageId={} invoiceId={}", messageId, invoiceId, e);
                nack(channel, deliveryTag, true, "temporary repository failure");
            } else {
                LOGGER.warn("Aggregator permanently invalid event messageId={} invoiceId={} reason={}",
                        messageId,
                        invoiceId,
                        safeMessage(e.getMessage()));
                reject(channel, deliveryTag, "permanent processing failure");
            }
        } catch (RuntimeException e) {
            LOGGER.error("Aggregator unexpected processor failure messageId={} invoiceId={}", messageId, invoiceId, e);
            nack(channel, deliveryTag, true, "unexpected processor failure");
        }
    }

    private boolean validateEnvelope(
            InvoiceEvent event,
            InvoiceStatus expectedStatus,
            String routingKey,
            long deliveryTag) {
        String messageId = event.getMessageId();
        String invoiceId = invoiceId(event);
        if (event.getStatus() != expectedStatus) {
            LOGGER.warn("Aggregator RabbitMQ routing/status mismatch messageId={} invoiceId={} routingKey={} expectedStatus={} actualStatus={}",
                    messageId,
                    invoiceId,
                    routingKey,
                    expectedStatus,
                    event.getStatus());
            return false;
        }
        if (messageId == null || messageId.isBlank()) {
            LOGGER.warn("Aggregator permanently invalid event missing messageId invoiceId={} deliveryTag={}",
                    invoiceId,
                    deliveryTag);
            return false;
        }
        if (event.getEventTimestamp() == null || event.getEventTimestamp().isBlank()) {
            LOGGER.warn("Aggregator permanently invalid event missing eventTimestamp messageId={} invoiceId={}",
                    messageId,
                    invoiceId);
            return false;
        }
        try {
            Instant.parse(event.getEventTimestamp());
        } catch (DateTimeParseException e) {
            LOGGER.warn("Aggregator permanently invalid eventTimestamp messageId={} invoiceId={} reason={}",
                    messageId,
                    invoiceId,
                    safeMessage(e.getMessage()));
            return false;
        }
        if (event.getInvoice() == null) {
            LOGGER.warn("Aggregator permanently invalid event missing invoice messageId={}", messageId);
            return false;
        }
        if (invoiceId == null || invoiceId.isBlank()) {
            LOGGER.warn("Aggregator permanently invalid event missing invoiceId messageId={}", messageId);
            return false;
        }
        if (event.getRetryCount() < 0) {
            LOGGER.warn("Aggregator permanently invalid event negative retryCount messageId={} invoiceId={} retryCount={}",
                    messageId,
                    invoiceId,
                    event.getRetryCount());
            return false;
        }
        return true;
    }

    private void logProcessed(InvoiceEvent event, AggregationOutcome outcome) {
        String messageId = event.getMessageId();
        String invoiceId = invoiceId(event);
        LOGGER.info("Aggregator event processed messageId={} invoiceId={} status={} outcome={}",
                messageId,
                invoiceId,
                event.getStatus(),
                outcome);
        if (outcome == AggregationOutcome.DUPLICATE) {
            LOGGER.info("Aggregator duplicate event acknowledged messageId={} invoiceId={}", messageId, invoiceId);
        } else if (outcome == AggregationOutcome.STALE) {
            LOGGER.warn("Aggregator stale event acknowledged messageId={} invoiceId={}", messageId, invoiceId);
        }
    }

    private void ack(ConsumerChannel channel, long deliveryTag, String messageId, String invoiceId) throws IOException {
        try {
            LOGGER.debug("Aggregator RabbitMQ ACK operation deliveryTag={} messageId={} invoiceId={}",
                    deliveryTag,
                    messageId,
                    invoiceId);
            channel.basicAck(deliveryTag, false);
        } catch (IOException e) {
            LOGGER.error("Aggregator RabbitMQ acknowledgment failure deliveryTag={} messageId={} invoiceId={}",
                    deliveryTag,
                    messageId,
                    invoiceId,
                    e);
            throw e;
        }
    }

    private void reject(ConsumerChannel channel, long deliveryTag, String reason) throws IOException {
        try {
            LOGGER.debug("Aggregator RabbitMQ REJECT operation deliveryTag={} requeue=false reason={}",
                    deliveryTag,
                    reason);
            channel.basicReject(deliveryTag, false);
        } catch (IOException e) {
            LOGGER.error("Aggregator RabbitMQ acknowledgment failure operation=REJECT deliveryTag={} reason={}",
                    deliveryTag,
                    reason,
                    e);
            throw e;
        }
    }

    private void nack(ConsumerChannel channel, long deliveryTag, boolean requeue, String reason) throws IOException {
        try {
            LOGGER.debug("Aggregator RabbitMQ NACK operation deliveryTag={} requeue={} reason={}",
                    deliveryTag,
                    requeue,
                    reason);
            channel.basicNack(deliveryTag, false, requeue);
        } catch (IOException e) {
            LOGGER.error("Aggregator RabbitMQ acknowledgment failure operation=NACK deliveryTag={} requeue={} reason={}",
                    deliveryTag,
                    requeue,
                    reason,
                    e);
            throw e;
        }
    }

    private void closeSetupChannel(ConsumerChannel channel) throws IOException {
        try {
            channel.close();
        } catch (IOException e) {
            LOGGER.error("Aggregator RabbitMQ topology channel shutdown cleanup failure message={}",
                    safeMessage(e.getMessage()),
                    e);
            throw e;
        }
    }

    private void closeRegistration(ConsumerRegistration registration) {
        try {
            registration.channel().basicCancel(registration.consumerTag());
        } catch (IOException e) {
            LOGGER.error("Aggregator RabbitMQ consumer cancel cleanup failure consumerTag={} message={}",
                    registration.consumerTag(),
                    safeMessage(e.getMessage()),
                    e);
        }

        try {
            registration.channel().close();
        } catch (IOException e) {
            LOGGER.error("Aggregator RabbitMQ consumer channel shutdown cleanup failure consumerTag={} message={}",
                    registration.consumerTag(),
                    safeMessage(e.getMessage()),
                    e);
        }
    }

    private static ConsumerConnectionProvider createConnectionProvider(AggregatorConfig config) {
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
        return () -> new NativeConsumerConnection(connectionFactory.newConnection(CONNECTION_NAME));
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

    record ConsumerDelivery(
            long deliveryTag,
            String routingKey,
            boolean redelivered,
            byte[] body,
            String messageId) {
    }

    record ConsumerRegistration(ConsumerChannel channel, String consumerTag) {
    }

    @FunctionalInterface
    interface ConsumerConnectionProvider {
        ConsumerConnection newConnection() throws IOException, TimeoutException;
    }

    @FunctionalInterface
    interface ConsumerDeliveryCallback {
        void handle(ConsumerDelivery delivery) throws IOException;
    }

    @FunctionalInterface
    interface ConsumerCancelCallback {
        void handle(String consumerTag);
    }

    interface ConsumerConnection {
        ConsumerChannel createChannel() throws IOException;

        void close(int timeoutMs) throws IOException;
    }

    interface ConsumerChannel {
        void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) throws IOException;

        void queueDeclare(String queueName, boolean durable, boolean exclusive, boolean autoDelete) throws IOException;

        void queueBind(String queueName, String exchangeName, String routingKey) throws IOException;

        void basicQos(int prefetch) throws IOException;

        String basicConsume(
                String queueName,
                boolean autoAck,
                ConsumerDeliveryCallback deliveryCallback,
                ConsumerCancelCallback cancelCallback) throws IOException;

        void basicAck(long deliveryTag, boolean multiple) throws IOException;

        void basicReject(long deliveryTag, boolean requeue) throws IOException;

        void basicNack(long deliveryTag, boolean multiple, boolean requeue) throws IOException;

        void basicCancel(String consumerTag) throws IOException;

        void close() throws IOException;
    }

    private static final class NativeConsumerConnection implements ConsumerConnection {
        private final Connection connection;

        private NativeConsumerConnection(Connection connection) {
            this.connection = connection;
        }

        @Override
        public ConsumerChannel createChannel() throws IOException {
            return new NativeConsumerChannel(connection.createChannel());
        }

        @Override
        public void close(int timeoutMs) throws IOException {
            connection.close(timeoutMs);
        }
    }

    private static final class NativeConsumerChannel implements ConsumerChannel {
        private final Channel channel;

        private NativeConsumerChannel(Channel channel) {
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
        public void queueDeclare(String queueName, boolean durable, boolean exclusive, boolean autoDelete)
                throws IOException {
            channel.queueDeclare(queueName, durable, exclusive, autoDelete, Collections.emptyMap());
        }

        @Override
        public void queueBind(String queueName, String exchangeName, String routingKey) throws IOException {
            channel.queueBind(queueName, exchangeName, routingKey);
        }

        @Override
        public void basicQos(int prefetch) throws IOException {
            channel.basicQos(prefetch);
        }

        @Override
        public String basicConsume(
                String queueName,
                boolean autoAck,
                ConsumerDeliveryCallback deliveryCallback,
                ConsumerCancelCallback cancelCallback) throws IOException {
            return channel.basicConsume(
                    queueName,
                    autoAck,
                    (consumerTag, delivery) -> deliveryCallback.handle(new ConsumerDelivery(
                            delivery.getEnvelope().getDeliveryTag(),
                            delivery.getEnvelope().getRoutingKey(),
                            delivery.getEnvelope().isRedeliver(),
                            delivery.getBody(),
                            delivery.getProperties().getMessageId())),
                    cancelCallback::handle);
        }

        @Override
        public void basicAck(long deliveryTag, boolean multiple) throws IOException {
            channel.basicAck(deliveryTag, multiple);
        }

        @Override
        public void basicReject(long deliveryTag, boolean requeue) throws IOException {
            channel.basicReject(deliveryTag, requeue);
        }

        @Override
        public void basicNack(long deliveryTag, boolean multiple, boolean requeue) throws IOException {
            channel.basicNack(deliveryTag, multiple, requeue);
        }

        @Override
        public void basicCancel(String consumerTag) throws IOException {
            channel.basicCancel(consumerTag);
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
