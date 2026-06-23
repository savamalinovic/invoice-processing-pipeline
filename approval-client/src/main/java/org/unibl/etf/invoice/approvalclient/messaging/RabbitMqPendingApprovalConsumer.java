package org.unibl.etf.invoice.approvalclient.messaging;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalCoordinator;
import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalRegistrationException;
import org.unibl.etf.invoice.approvalclient.config.ApprovalClientConfig;
import org.unibl.etf.invoice.approvalclient.processing.ManualDecisionEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;

public class RabbitMqPendingApprovalConsumer implements PendingApprovalConsumer {
    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitMqPendingApprovalConsumer.class);
    private static final String CONNECTION_NAME = "approval-client-consumer";
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final String host;
    private final int port;
    private final String virtualHost;
    private final String exchangeName;
    private final String exchangeType;
    private final String queueName;
    private final String routingKey;
    private final boolean queueDurable;
    private final boolean queueExclusive;
    private final boolean queueAutoDelete;
    private final int prefetch;
    private final int shutdownTimeoutMs;
    private final PendingApprovalCoordinator coordinator;
    private final InvoiceEventJsonCodec jsonCodec;
    private final ConsumerConnectionProvider connectionProvider;
    private final Object channelLock = new Object();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile ConsumerConnection connection;
    private volatile ConsumerChannel channel;
    private volatile String consumerTag;

    public RabbitMqPendingApprovalConsumer(
            ApprovalClientConfig config,
            PendingApprovalCoordinator coordinator,
            InvoiceEventJsonCodec jsonCodec) {
        this(config, coordinator, jsonCodec, createConnectionProvider(config));
    }

    RabbitMqPendingApprovalConsumer(
            ApprovalClientConfig config,
            PendingApprovalCoordinator coordinator,
            InvoiceEventJsonCodec jsonCodec,
            ConsumerConnectionProvider connectionProvider) {
        this(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING,
                RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                true,
                false,
                false,
                config.getRabbitMqConsumerPrefetch(),
                config.getRabbitMqShutdownTimeoutMs(),
                coordinator,
                jsonCodec,
                connectionProvider);
    }

    RabbitMqPendingApprovalConsumer(
            String host,
            int port,
            String virtualHost,
            String exchangeName,
            String exchangeType,
            String queueName,
            String routingKey,
            boolean queueDurable,
            boolean queueExclusive,
            boolean queueAutoDelete,
            int prefetch,
            int shutdownTimeoutMs,
            PendingApprovalCoordinator coordinator,
            InvoiceEventJsonCodec jsonCodec,
            ConsumerConnectionProvider connectionProvider) {
        this.host = requireNotBlank(host, "host");
        this.port = requirePort(port);
        this.virtualHost = requireNotBlank(virtualHost, "virtualHost");
        this.exchangeName = requireNotBlank(exchangeName, "exchangeName");
        this.exchangeType = requireNotBlank(exchangeType, "exchangeType");
        this.queueName = requireNotBlank(queueName, "queueName");
        this.routingKey = requireNotBlank(routingKey, "routingKey");
        this.queueDurable = queueDurable;
        this.queueExclusive = queueExclusive;
        this.queueAutoDelete = queueAutoDelete;
        this.prefetch = requirePositive(prefetch, "prefetch");
        this.shutdownTimeoutMs = requirePositive(shutdownTimeoutMs, "shutdownTimeoutMs");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider must not be null");
    }

    @Override
    public void start() throws PendingApprovalConsumerException {
        if (closed.get()) {
            throw new PendingApprovalConsumerException("RabbitMQ pending approval consumer is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new PendingApprovalConsumerException("RabbitMQ pending approval consumer has already been started");
        }
        LOGGER.info("RabbitMQ pending approval consumer startup beginning");
        try {
            ConsumerConnection createdConnection = connectionProvider.newConnection();
            ConsumerChannel createdChannel = createdConnection.createChannel();
            synchronized (channelLock) {
                declareTopology(createdChannel);
                createdChannel.basicQos(prefetch);
                consumerTag = createdChannel.basicConsume(
                        queueName,
                        false,
                        delivery -> processDelivery(createdChannel, delivery),
                        tag -> LOGGER.warn("RabbitMQ pending approval consumer cancelled consumerTag={}", tag));
            }
            connection = createdConnection;
            channel = createdChannel;
            LOGGER.info("RabbitMQ pending approval consumer connected host={} port={} virtualHost={} queue={} prefetch={}",
                    host,
                    port,
                    virtualHost,
                    queueName,
                    prefetch);
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOGGER.error("RabbitMQ pending approval consumer startup failure host={} port={} virtualHost={} queue={}",
                    host,
                    port,
                    virtualHost,
                    queueName,
                    e);
            close();
            throw new PendingApprovalConsumerException("RabbitMQ pending approval consumer startup failed host="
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
        LOGGER.info("RabbitMQ pending approval consumer shutdown beginning");
        ConsumerChannel currentChannel = channel;
        if (currentChannel != null) {
            synchronized (channelLock) {
                if (consumerTag != null) {
                    try {
                        currentChannel.basicCancel(consumerTag);
                    } catch (IOException e) {
                        LOGGER.warn("RabbitMQ pending approval consumer cancel cleanup failure consumerTag={} message={}",
                                consumerTag,
                                safeMessage(e.getMessage()),
                                e);
                    }
                }
                try {
                    currentChannel.close();
                } catch (IOException e) {
                    LOGGER.warn("RabbitMQ pending approval consumer channel shutdown cleanup failure message={}",
                            safeMessage(e.getMessage()), e);
                }
            }
        }
        ConsumerConnection currentConnection = connection;
        if (currentConnection != null) {
            try {
                currentConnection.close(shutdownTimeoutMs);
            } catch (IOException e) {
                LOGGER.error("RabbitMQ pending approval consumer connection shutdown cleanup failure message={}",
                        safeMessage(e.getMessage()), e);
            }
        }
        LOGGER.info("RabbitMQ pending approval consumer shutdown completed");
    }

    private void declareTopology(ConsumerChannel channel) throws IOException {
        channel.exchangeDeclare(exchangeName, exchangeType, true, false, false);
        channel.queueDeclare(queueName, queueDurable, queueExclusive, queueAutoDelete);
        channel.queueBind(queueName, exchangeName, routingKey);
        LOGGER.info("RabbitMQ approval-client topology declared exchange={} queue={} routingKey={}",
                exchangeName,
                queueName,
                routingKey);
    }

    private void processDelivery(ConsumerChannel channel, ConsumerDelivery delivery) throws IOException {
        long deliveryTag = delivery.deliveryTag();
        if (closed.get()) {
            nack(channel, deliveryTag, true, "consumer closing");
            return;
        }
        LOGGER.debug("Pending approval delivery received routingKey={} deliveryTag={} redelivered={} bodyBytes={}",
                delivery.routingKey(),
                deliveryTag,
                delivery.redelivered(),
                delivery.body() == null ? 0 : delivery.body().length);

        if (!routingKey.equals(delivery.routingKey())) {
            LOGGER.warn("Malformed pending approval delivery rejected reason=incompatible-routing routingKey={} expected={} deliveryTag={}",
                    delivery.routingKey(),
                    routingKey,
                    deliveryTag);
            reject(channel, deliveryTag, "incompatible routing key");
            return;
        }

        InvoiceEvent event;
        try {
            event = jsonCodec.deserialize(delivery.body());
        } catch (InvoiceEventJsonException e) {
            LOGGER.warn("Malformed pending approval JSON rejected messageId={} bodyBytes={} reason={}",
                    delivery.messageId(),
                    delivery.body() == null ? 0 : delivery.body().length,
                    safeMessage(e.getMessage()));
            reject(channel, deliveryTag, "malformed JSON");
            return;
        }

        String permanentProblem = permanentInputProblem(event);
        if (permanentProblem != null) {
            LOGGER.warn("Malformed pending approval event rejected messageId={} invoiceId={} reason={}",
                    event.getMessageId(),
                    invoiceId(event),
                    permanentProblem);
            reject(channel, deliveryTag, permanentProblem);
            return;
        }

        PendingDeliverySettlement settlement =
                new RabbitMqPendingDeliverySettlement(channel, deliveryTag, channelLock);
        try {
            coordinator.register(event, settlement);
        } catch (PendingApprovalRegistrationException e) {
            if (isDuplicateRegistration(e)) {
                LOGGER.warn("Duplicate pending approval delivery rejected without requeue messageId={} invoiceId={} reason={}",
                        event.getMessageId(),
                        invoiceId(event),
                        safeMessage(e.getMessage()));
                reject(channel, deliveryTag, "duplicate active request");
            } else {
                LOGGER.warn("Pending approval registration failed, delivery requeued messageId={} invoiceId={} reason={}",
                        event.getMessageId(),
                        invoiceId(event),
                        safeMessage(e.getMessage()));
                nack(channel, deliveryTag, true, "registration failure");
            }
        } catch (RuntimeException e) {
            LOGGER.error("Unexpected pending approval consumer failure messageId={} invoiceId={}",
                    event.getMessageId(),
                    invoiceId(event),
                    e);
            nack(channel, deliveryTag, true, "unexpected registration failure");
        }
    }

    private String permanentInputProblem(InvoiceEvent event) {
        if (event.getStatus() != InvoiceStatus.PENDING_APPROVAL) {
            return "status must be PENDING_APPROVAL";
        }
        if (event.getMessageId() == null || event.getMessageId().isBlank()) {
            return "messageId must not be blank";
        }
        if (event.getInvoice() == null) {
            return "invoice must not be null";
        }
        if (event.getInvoice().getId() == null || event.getInvoice().getId().isBlank()) {
            return "invoiceId must not be blank";
        }
        if (event.getInvoice().getTotalBam() == null) {
            return "totalBam must not be null";
        }
        if (event.getInvoice().getTotalBam().compareTo(BigDecimal.ZERO) <= 0) {
            return "totalBam must be greater than zero";
        }
        if (event.getInvoice().getRateSource() == null) {
            return "rateSource must not be null";
        }
        if (!ManualDecisionEventFactory.REASON_MANUAL_APPROVAL_REQUIRED.equals(event.getReason())) {
            return "reason must be MANUAL_APPROVAL_REQUIRED";
        }
        if (event.getRetryCount() < 0) {
            return "retryCount must not be negative";
        }
        return null;
    }

    private void reject(ConsumerChannel channel, long deliveryTag, String reason) throws IOException {
        try {
            synchronized (channelLock) {
                channel.basicReject(deliveryTag, false);
            }
        } catch (IOException e) {
            LOGGER.error("Pending approval consumer settlement failure action=reject deliveryTag={} reason={}",
                    deliveryTag,
                    reason,
                    e);
            throw e;
        }
    }

    private void nack(ConsumerChannel channel, long deliveryTag, boolean requeue, String reason) throws IOException {
        try {
            synchronized (channelLock) {
                channel.basicNack(deliveryTag, false, requeue);
            }
        } catch (IOException e) {
            LOGGER.error("Pending approval consumer settlement failure action=nack deliveryTag={} requeue={} reason={}",
                    deliveryTag,
                    requeue,
                    reason,
                    e);
            throw e;
        }
    }

    private static ConsumerConnectionProvider createConnectionProvider(ApprovalClientConfig config) {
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

    private static boolean isDuplicateRegistration(PendingApprovalRegistrationException e) {
        return e.getMessage() != null && e.getMessage().contains("Duplicate active");
    }

    private static String invoiceId(InvoiceEvent event) {
        return event == null || event.getInvoice() == null ? null : event.getInvoice().getId();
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

    interface ConsumerChannel extends RabbitMqPendingDeliverySettlement.PendingSettlementChannel {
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

        void basicReject(long deliveryTag, boolean requeue) throws IOException;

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
