package org.unibl.etf.invoice.enrichment.messaging;

import java.io.IOException;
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

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

public class RabbitMqValidatedInvoiceConsumer implements ValidatedInvoiceConsumer {
    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitMqValidatedInvoiceConsumer.class);
    private static final String CONNECTION_NAME = "enrichment-service-consumer";
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final String host;
    private final int port;
    private final String virtualHost;
    private final String exchangeName;
    private final String exchangeType;
    private final String queueName;
    private final String routingKey;
    private final int prefetch;
    private final int consumerCount;
    private final int shutdownTimeoutMs;
    private final InvoiceEventHandler handler;
    private final InvoiceEventJsonCodec jsonCodec;
    private final ConsumerConnectionProvider connectionProvider;
    private final List<ConsumerRegistration> registrations = new ArrayList<>();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile ConsumerConnection connection;

    public RabbitMqValidatedInvoiceConsumer(EnrichmentConfig config, InvoiceEventHandler handler) {
        this(config, handler, new InvoiceEventJsonCodec());
    }

    public RabbitMqValidatedInvoiceConsumer(
            EnrichmentConfig config,
            InvoiceEventHandler handler,
            InvoiceEventJsonCodec jsonCodec) {
        this(config, handler, jsonCodec, createConnectionProvider(config));
    }

    RabbitMqValidatedInvoiceConsumer(
            EnrichmentConfig config,
            InvoiceEventHandler handler,
            InvoiceEventJsonCodec jsonCodec,
            ConsumerConnectionProvider connectionProvider) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_ENRICHMENT_VALIDATED,
                RabbitMqTopology.ROUTING_VALIDATED,
                config.getRabbitMqConsumerPrefetch(),
                config.getRabbitMqConsumerCount(),
                config.getRabbitMqShutdownTimeoutMs(),
                handler,
                jsonCodec,
                connectionProvider);
    }

    RabbitMqValidatedInvoiceConsumer(
            String host,
            int port,
            String virtualHost,
            String exchangeName,
            String exchangeType,
            String queueName,
            String routingKey,
            int prefetch,
            int consumerCount,
            int shutdownTimeoutMs,
            InvoiceEventHandler handler,
            InvoiceEventJsonCodec jsonCodec,
            ConsumerConnectionProvider connectionProvider) {
        this.host = requireNotBlank(host, "host");
        this.port = requirePort(port);
        this.virtualHost = requireNotBlank(virtualHost, "virtualHost");
        this.exchangeName = requireNotBlank(exchangeName, "exchangeName");
        this.exchangeType = requireNotBlank(exchangeType, "exchangeType");
        this.queueName = requireNotBlank(queueName, "queueName");
        this.routingKey = requireNotBlank(routingKey, "routingKey");
        this.prefetch = requirePositive(prefetch, "prefetch");
        this.consumerCount = requirePositive(consumerCount, "consumerCount");
        this.shutdownTimeoutMs = requirePositive(shutdownTimeoutMs, "shutdownTimeoutMs");
        this.handler = Objects.requireNonNull(handler, "handler must not be null");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider must not be null");
    }

    @Override
    public void start() throws InvoiceConsumerException {
        if (closed.get()) {
            throw new InvoiceConsumerException("RabbitMQ validated invoice consumer is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new InvoiceConsumerException("RabbitMQ validated invoice consumer has already been started");
        }

        LOGGER.info("RabbitMQ validated invoice consumer startup beginning");
        try {
            ConsumerConnection createdConnection = connectionProvider.newConnection();
            connection = createdConnection;
            for (int i = 0; i < consumerCount; i++) {
                ConsumerChannel channel = createdConnection.createChannel();
                declareTopology(channel);
                channel.basicQos(prefetch);
                String consumerTag = channel.basicConsume(
                        queueName,
                        false,
                        delivery -> processDelivery(channel, delivery),
                        tag -> LOGGER.warn("RabbitMQ consumer cancellation initiated by broker consumerTag={}", tag));
                registrations.add(new ConsumerRegistration(channel, consumerTag));
                LOGGER.info("RabbitMQ validated invoice consumer registered queue={} consumerTag={}",
                        queueName,
                        consumerTag);
            }
            LOGGER.info(
                    "RabbitMQ validated invoice consumer connected host={} port={} virtualHost={} queue={}",
                    host,
                    port,
                    virtualHost,
                    queueName);
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOGGER.error(
                    "RabbitMQ validated invoice consumer startup failure host={} port={} virtualHost={} queue={}",
                    host,
                    port,
                    virtualHost,
                    queueName,
                    e);
            close();
            throw new InvoiceConsumerException("RabbitMQ validated invoice consumer startup failed host="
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

        LOGGER.info("RabbitMQ validated invoice consumer shutdown beginning");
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
                LOGGER.error("RabbitMQ consumer connection shutdown cleanup failure message={}",
                        safeMessage(e.getMessage()), e);
            }
        }
        LOGGER.info("RabbitMQ validated invoice consumer shutdown completed");
    }

    @Override
    public String toString() {
        return "RabbitMqValidatedInvoiceConsumer{"
                + "host='" + host + '\''
                + ", port=" + port
                + ", virtualHost='" + virtualHost + '\''
                + ", exchangeName='" + exchangeName + '\''
                + ", queueName='" + queueName + '\''
                + ", routingKey='" + routingKey + '\''
                + ", prefetch=" + prefetch
                + ", consumerCount=" + consumerCount
                + ", shutdownTimeoutMs=" + shutdownTimeoutMs
                + '}';
    }

    private void declareTopology(ConsumerChannel channel) throws IOException {
        channel.exchangeDeclare(exchangeName, exchangeType, true, false, false);
        channel.queueDeclare(queueName, true, false, false);
        channel.queueBind(queueName, exchangeName, routingKey);
        LOGGER.info("RabbitMQ enrichment topology declared exchange={} queue={} routingKey={}",
                exchangeName,
                queueName,
                routingKey);
    }

    private void processDelivery(ConsumerChannel channel, ConsumerDelivery delivery) throws IOException {
        String deliveryRoutingKey = delivery.routingKey();
        long deliveryTag = delivery.deliveryTag();
        int bodyLength = delivery.body() == null ? 0 : delivery.body().length;

        if (!routingKey.equals(deliveryRoutingKey)) {
            LOGGER.warn("RabbitMQ incompatible routing key routingKey={} expected={} deliveryTag={}",
                    deliveryRoutingKey,
                    routingKey,
                    deliveryTag);
            reject(channel, deliveryTag, "incompatible routing key");
            return;
        }

        InvoiceEvent event;
        try {
            event = jsonCodec.deserialize(delivery.body());
        } catch (InvoiceEventJsonException e) {
            LOGGER.warn("RabbitMQ malformed invoice event JSON messageId={} routingKey={} bodyBytes={} reason={}",
                    delivery.messageId(),
                    deliveryRoutingKey,
                    bodyLength,
                    safeMessage(e.getMessage()));
            reject(channel, deliveryTag, "malformed JSON");
            return;
        }

        String messageId = event.getMessageId();
        String invoiceId = invoiceId(event);
        LOGGER.debug(
                "RabbitMQ message received messageId={} invoiceId={} routingKey={} bodyBytes={} redelivered={}",
                messageId,
                invoiceId,
                deliveryRoutingKey,
                bodyLength,
                delivery.redelivered());

        if (event.getStatus() != InvoiceStatus.VALIDATED) {
            LOGGER.warn("RabbitMQ incompatible invoice event status messageId={} invoiceId={} status={}",
                    messageId,
                    invoiceId,
                    event.getStatus());
            reject(channel, deliveryTag, "incompatible event status");
            return;
        }
        if (event.getInvoice() == null) {
            LOGGER.warn("RabbitMQ invoice event missing invoice messageId={}", messageId);
            reject(channel, deliveryTag, "missing invoice");
            return;
        }
        if (messageId == null || messageId.isBlank()) {
            LOGGER.warn("RabbitMQ invoice event missing messageId invoiceId={}", invoiceId);
            reject(channel, deliveryTag, "missing messageId");
            return;
        }

        try {
            LOGGER.debug("RabbitMQ handler invocation beginning messageId={} invoiceId={}", messageId, invoiceId);
            handler.handle(event);
            LOGGER.debug("RabbitMQ handler invocation completed messageId={} invoiceId={}", messageId, invoiceId);
            ack(channel, deliveryTag, messageId, invoiceId);
            LOGGER.info("RabbitMQ message successfully handled and acknowledged messageId={} invoiceId={}",
                    messageId,
                    invoiceId);
        } catch (InvoiceEventHandlingException e) {
            if (e.shouldRequeue()) {
                LOGGER.warn("RabbitMQ handler temporary failure, requeue requested messageId={} invoiceId={} reason={}",
                        messageId,
                        invoiceId,
                        safeMessage(e.getMessage()));
                nack(channel, deliveryTag, true, "temporary handler failure");
            } else {
                LOGGER.warn("RabbitMQ handler permanent rejection messageId={} invoiceId={} reason={}",
                        messageId,
                        invoiceId,
                        safeMessage(e.getMessage()));
                reject(channel, deliveryTag, "permanent handler failure");
            }
        } catch (RuntimeException e) {
            LOGGER.error("RabbitMQ unexpected handler runtime failure messageId={} invoiceId={}",
                    messageId,
                    invoiceId,
                    e);
            nack(channel, deliveryTag, true, "unexpected handler runtime failure");
        }
    }

    private void ack(ConsumerChannel channel, long deliveryTag, String messageId, String invoiceId) throws IOException {
        try {
            LOGGER.debug("RabbitMQ ack operation deliveryTag={} messageId={} invoiceId={}",
                    deliveryTag,
                    messageId,
                    invoiceId);
            channel.basicAck(deliveryTag, false);
        } catch (IOException e) {
            LOGGER.error("RabbitMQ acknowledgment failure deliveryTag={} messageId={} invoiceId={}",
                    deliveryTag,
                    messageId,
                    invoiceId,
                    e);
            throw e;
        }
    }

    private void reject(ConsumerChannel channel, long deliveryTag, String reason) throws IOException {
        try {
            LOGGER.debug("RabbitMQ reject operation deliveryTag={} requeue=false reason={}", deliveryTag, reason);
            channel.basicReject(deliveryTag, false);
        } catch (IOException e) {
            LOGGER.error("RabbitMQ rejection failure deliveryTag={} reason={}", deliveryTag, reason, e);
            throw e;
        }
    }

    private void nack(ConsumerChannel channel, long deliveryTag, boolean requeue, String reason) throws IOException {
        try {
            LOGGER.debug("RabbitMQ nack operation deliveryTag={} requeue={} reason={}", deliveryTag, requeue, reason);
            channel.basicNack(deliveryTag, false, requeue);
        } catch (IOException e) {
            LOGGER.error("RabbitMQ negative acknowledgment failure deliveryTag={} requeue={} reason={}",
                    deliveryTag,
                    requeue,
                    reason,
                    e);
            throw e;
        }
    }

    private void closeRegistration(ConsumerRegistration registration) {
        try {
            registration.channel().basicCancel(registration.consumerTag());
        } catch (IOException e) {
            LOGGER.error("RabbitMQ consumer cancel cleanup failure consumerTag={} message={}",
                    registration.consumerTag(),
                    safeMessage(e.getMessage()),
                    e);
        }

        try {
            registration.channel().close();
        } catch (IOException e) {
            LOGGER.error("RabbitMQ consumer channel shutdown cleanup failure consumerTag={} message={}",
                    registration.consumerTag(),
                    safeMessage(e.getMessage()),
                    e);
        }
    }

    private static ConsumerConnectionProvider createConnectionProvider(EnrichmentConfig config) {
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
