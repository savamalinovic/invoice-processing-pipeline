package org.unibl.etf.invoice.approvalclient.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;

import org.unibl.etf.invoice.approvalclient.backend.ManualDecisionResult;
import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalCoordinator;
import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalListener;
import org.unibl.etf.invoice.approvalclient.config.ApprovalClientConfig;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;
import org.unibl.etf.invoice.approvalclient.processing.ManualDecisionEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

@EnabledIfSystemProperty(named = "rabbitmq.integration.tests", matches = "true")
class RabbitMqApprovalClientIntegrationTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-23T13:00:00Z");

    @Test
    void manualApprovalPublishesApprovedEvent() throws Exception {
        runDecisionScenario(InvoiceStatus.APPROVED, null);
    }

    @Test
    void manualRejectionPublishesRejectedEventWithUnicodeReason() throws Exception {
        runDecisionScenario(InvoiceStatus.REJECTED, "  Odobrenje odbijeno: čćžšđ  ");
    }

    private static void runDecisionScenario(InvoiceStatus decision, String rejectionReason) throws Exception {
        ApprovalClientConfig config = new ApprovalClientConfig();
        InvoiceEventJsonCodec jsonCodec = new InvoiceEventJsonCodec();
        ConnectionFactory connectionFactory = connectionFactory(config);
        String suffix = UUID.randomUUID().toString();
        String exchange = "it.approval-client." + suffix;
        String pendingQueue = "it.q.approval-client.pending." + suffix;
        String approvedOutputQueue = "it.q.approval-client.approved." + suffix;
        String rejectedOutputQueue = "it.q.approval-client.rejected." + suffix;
        String pendingRouting = RabbitMqTopology.ROUTING_PENDING_APPROVAL;
        String approvedRouting = RabbitMqTopology.ROUTING_APPROVED;
        String rejectedRouting = RabbitMqTopology.ROUTING_REJECTED;

        RabbitMqManualDecisionPublisher publisher = new RabbitMqManualDecisionPublisher(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                exchange,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                approvedRouting,
                rejectedRouting,
                config.getRabbitMqPublisherConfirmTimeoutMs(),
                jsonCodec,
                () -> new RealPublisherConnection(connectionFactory.newConnection("it-approval-client-publisher")));
        RecordingListener listener = new RecordingListener();
        PendingApprovalCoordinator coordinator = new PendingApprovalCoordinator(
                new ManualDecisionEventFactory(
                        Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                        () -> "manual-decision-" + UUID.randomUUID()),
                publisher,
                jsonCodec,
                listener,
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                1,
                10,
                1000,
                config.getRabbitMqShutdownTimeoutMs());
        RabbitMqPendingApprovalConsumer consumer = new RabbitMqPendingApprovalConsumer(
                config.getRabbitMqHost(),
                config.getRabbitMqPort(),
                config.getRabbitMqVirtualHost(),
                exchange,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                pendingQueue,
                pendingRouting,
                false,
                true,
                true,
                5,
                config.getRabbitMqShutdownTimeoutMs(),
                coordinator,
                jsonCodec,
                () -> new RealConsumerConnection(connectionFactory.newConnection("it-approval-client-consumer")));

        try (Connection setupConnection = connectionFactory.newConnection("it-approval-client-setup");
                Channel setupChannel = setupConnection.createChannel()) {
            setupChannel.exchangeDeclare(exchange, RabbitMqTopology.EVENTS_EXCHANGE_TYPE, true);
            setupChannel.queueDeclare(approvedOutputQueue, false, true, true, Collections.emptyMap());
            setupChannel.queueDeclare(rejectedOutputQueue, false, true, true, Collections.emptyMap());
            setupChannel.queueBind(approvedOutputQueue, exchange, RabbitMqTopology.ROUTING_APPROVED);
            setupChannel.queueBind(rejectedOutputQueue, exchange, RabbitMqTopology.ROUTING_REJECTED);

            publisher.start();
            consumer.start();

            InvoiceEvent pending = pendingEvent("pending-" + suffix);
            setupChannel.basicPublish(
                    exchange,
                    pendingRouting,
                    true,
                    new AMQP.BasicProperties.Builder()
                            .deliveryMode(2)
                            .contentType("application/json")
                            .contentEncoding("UTF-8")
                            .messageId(pending.getMessageId())
                            .type(pendingRouting)
                            .build(),
                    jsonCodec.serialize(pending));

            assertTrue(listener.added.await(5, TimeUnit.SECONDS));
            PendingApprovalRequest request = listener.request;
            assertNotNull(request);

            ManualDecisionResult result = decision == InvoiceStatus.APPROVED
                    ? coordinator.approve(request.getRequestId()).toCompletableFuture().get(5, TimeUnit.SECONDS)
                    : coordinator.reject(request.getRequestId(), rejectionReason)
                            .toCompletableFuture()
                            .get(5, TimeUnit.SECONDS);

            String expectedRoutingKey = decision == InvoiceStatus.APPROVED
                    ? RabbitMqTopology.ROUTING_APPROVED
                    : RabbitMqTopology.ROUTING_REJECTED;
            String outputQueue = decision == InvoiceStatus.APPROVED ? approvedOutputQueue : rejectedOutputQueue;
            OutputMessage output = awaitOutput(setupChannel, outputQueue, jsonCodec);
            InvoiceEvent outgoing = output.event();
            assertEquals(expectedRoutingKey, output.routingKey());
            assertEquals(decision, outgoing.getStatus());
            assertEquals(result.getOutgoingMessageId(), outgoing.getMessageId());
            assertNotEquals(pending.getMessageId(), outgoing.getMessageId());
            assertEquals(pending.getInvoice(), outgoing.getInvoice());
            if (decision == InvoiceStatus.APPROVED) {
                assertEquals(ManualDecisionEventFactory.REASON_MANUAL_APPROVED, outgoing.getReason());
            } else {
                assertEquals("MANUAL_REJECTED: Odobrenje odbijeno: čćžšđ", outgoing.getReason());
            }
        } finally {
            consumer.close();
            coordinator.close();
            publisher.close();
            cleanup(connectionFactory, exchange, pendingQueue, approvedOutputQueue, rejectedOutputQueue);
        }
    }

    private static OutputMessage awaitOutput(Channel channel, String queue, InvoiceEventJsonCodec jsonCodec)
            throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        GetResponse response;
        do {
            response = channel.basicGet(queue, true);
            if (response != null) {
                return new OutputMessage(
                        response.getEnvelope().getRoutingKey(),
                        jsonCodec.deserialize(response.getBody()));
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out waiting for manual decision output");
    }

    private static void cleanup(
            ConnectionFactory connectionFactory,
            String exchange,
            String pendingQueue,
            String approvedOutputQueue,
            String rejectedOutputQueue)
            throws IOException, TimeoutException {
        try (Connection connection = connectionFactory.newConnection("it-approval-client-cleanup");
                Channel channel = connection.createChannel()) {
            deleteQueueIfPresent(channel, pendingQueue);
            deleteQueueIfPresent(channel, approvedOutputQueue);
            deleteQueueIfPresent(channel, rejectedOutputQueue);
            try {
                channel.exchangeDelete(exchange);
            } catch (IOException ignored) {
            }
        }
    }

    private static void deleteQueueIfPresent(Channel channel, String queueName) {
        try {
            channel.queueDelete(queueName);
        } catch (IOException ignored) {
        }
    }

    private static ConnectionFactory connectionFactory(ApprovalClientConfig config) {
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
        return connectionFactory;
    }

    private static InvoiceEvent pendingEvent(String messageId) {
        return new InvoiceEvent(
                messageId,
                "2026-06-23T12:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice(),
                List.of(),
                ManualDecisionEventFactory.REASON_MANUAL_APPROVAL_REQUIRED,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-IT",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                new BigDecimal("10.00"),
                RateSource.API);
    }

    private static final class RecordingListener implements PendingApprovalListener {
        private final CountDownLatch added = new CountDownLatch(1);
        private volatile PendingApprovalRequest request;

        @Override
        public void onPendingApprovalAdded(PendingApprovalRequest request) {
            this.request = request;
            added.countDown();
        }
    }

    private record OutputMessage(String routingKey, InvoiceEvent event) {
    }

    private record RealPublisherConnection(Connection connection)
            implements RabbitMqManualDecisionPublisher.PublisherConnection {
        @Override
        public RabbitMqManualDecisionPublisher.PublisherChannel createChannel() throws IOException {
            return new RealPublisherChannel(connection.createChannel());
        }

        @Override
        public void close() throws IOException {
            connection.close();
        }
    }

    private record RealPublisherChannel(Channel channel)
            implements RabbitMqManualDecisionPublisher.PublisherChannel {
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
        public void addReturnListener(java.util.function.Consumer<RabbitMqManualDecisionPublisher.ReturnedMessage> callback) {
            channel.addReturnListener(returned -> callback.accept(new RabbitMqManualDecisionPublisher.ReturnedMessage(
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
                throw new IOException("Timed out while closing channel", e);
            }
        }
    }

    private record RealConsumerConnection(Connection connection)
            implements RabbitMqPendingApprovalConsumer.ConsumerConnection {
        @Override
        public RabbitMqPendingApprovalConsumer.ConsumerChannel createChannel() throws IOException {
            return new RealConsumerChannel(connection.createChannel());
        }

        @Override
        public void close(int timeoutMs) throws IOException {
            connection.close(timeoutMs);
        }
    }

    private record RealConsumerChannel(Channel channel)
            implements RabbitMqPendingApprovalConsumer.ConsumerChannel {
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
                RabbitMqPendingApprovalConsumer.ConsumerDeliveryCallback deliveryCallback,
                RabbitMqPendingApprovalConsumer.ConsumerCancelCallback cancelCallback) throws IOException {
            return channel.basicConsume(
                    queueName,
                    autoAck,
                    (consumerTag, delivery) -> deliveryCallback.handle(new RabbitMqPendingApprovalConsumer.ConsumerDelivery(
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
                throw new IOException("Timed out while closing channel", e);
            }
        }
    }
}
