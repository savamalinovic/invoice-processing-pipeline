package org.unibl.etf.invoice.approvalclient.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalCoordinator;
import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalListener;
import org.unibl.etf.invoice.approvalclient.processing.ManualDecisionEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class RabbitMqPendingApprovalConsumerTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-23T12:30:00Z");

    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class,
                () -> new RabbitMqPendingApprovalConsumer(
                        "host",
                        5672,
                        "/",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING,
                        RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                        true,
                        false,
                        false,
                        10,
                        5000,
                        null,
                        new InvoiceEventJsonCodec(),
                        new FakeConnectionProvider()));
        assertThrows(NullPointerException.class,
                () -> new RabbitMqPendingApprovalConsumer(
                        "host",
                        5672,
                        "/",
                        RabbitMqTopology.EVENTS_EXCHANGE,
                        RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                        RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING,
                        RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                        true,
                        false,
                        false,
                        10,
                        5000,
                        coordinator(),
                        null,
                        new FakeConnectionProvider()));
    }

    @Test
    void startDeclaresOwnedQueueAndUsesManualAck() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqPendingApprovalConsumer consumer = consumer(provider, coordinator());

        consumer.start();

        FakeChannel channel = provider.connection.channel;
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE, channel.exchangeName);
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE_TYPE, channel.exchangeType);
        assertTrue(channel.exchangeDurable);
        assertEquals(RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING, channel.queueName);
        assertTrue(channel.queueDurable);
        assertFalse(channel.queueExclusive);
        assertFalse(channel.queueAutoDelete);
        assertEquals(RabbitMqTopology.ROUTING_PENDING_APPROVAL, channel.bindingKey);
        assertEquals(5, channel.prefetch);
        assertFalse(channel.autoAck);
    }

    @Test
    void validDeliveryRegistersAndRemainsUnacknowledgedUntilDecision() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        PendingApprovalCoordinator coordinator = coordinator();
        RabbitMqPendingApprovalConsumer consumer = consumer(provider, coordinator);
        consumer.start();

        provider.connection.channel.deliver(validBody(), RabbitMqTopology.ROUTING_PENDING_APPROVAL, 1L);

        assertEquals(1, coordinator.snapshot().size());
        assertEquals(0, provider.connection.channel.ackCount);
        coordinator.approve("message-pending").toCompletableFuture().get(2, TimeUnit.SECONDS);
        assertEquals(1, provider.connection.channel.ackCount);
    }

    @Test
    void malformedAndDuplicateDeliveriesAreRejectedWithoutRequeue() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        PendingApprovalCoordinator coordinator = coordinator();
        RabbitMqPendingApprovalConsumer consumer = consumer(provider, coordinator);
        consumer.start();

        provider.connection.channel.deliver("not-json".getBytes(), RabbitMqTopology.ROUTING_PENDING_APPROVAL, 1L);
        provider.connection.channel.deliver(validBody(), RabbitMqTopology.ROUTING_PENDING_APPROVAL, 2L);
        provider.connection.channel.deliver(validBody(), RabbitMqTopology.ROUTING_PENDING_APPROVAL, 3L);

        assertEquals(2, provider.connection.channel.rejectCount);
        assertFalse(provider.connection.channel.lastRejectRequeue);
        assertEquals(1, coordinator.snapshot().size());
    }

    @Test
    void repeatedCloseIsSafeAndStartAfterCloseIsRejected() {
        RabbitMqPendingApprovalConsumer consumer = consumer(new FakeConnectionProvider(), coordinator());

        consumer.close();
        consumer.close();

        assertThrows(PendingApprovalConsumerException.class, consumer::start);
    }

    private static RabbitMqPendingApprovalConsumer consumer(
            FakeConnectionProvider provider,
            PendingApprovalCoordinator coordinator) {
        return new RabbitMqPendingApprovalConsumer(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING,
                RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                true,
                false,
                false,
                5,
                5000,
                coordinator,
                new InvoiceEventJsonCodec(),
                provider);
    }

    private static PendingApprovalCoordinator coordinator() {
        return new PendingApprovalCoordinator(
                new ManualDecisionEventFactory(
                        Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                        () -> "outgoing-message"),
                new NoOpPublisher(),
                new InvoiceEventJsonCodec(),
                PendingApprovalListener.NO_OP,
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                1,
                10,
                100,
                1000);
    }

    private static byte[] validBody() {
        try {
            return new InvoiceEventJsonCodec().serialize(pendingEventUnchecked());
        } catch (InvoiceEventJsonException e) {
            throw new IllegalStateException(e);
        }
    }

    private static InvoiceEvent pendingEventUnchecked() {
        return new InvoiceEvent(
                "message-pending",
                "2026-06-23T12:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice(),
                List.of(),
                ManualDecisionEventFactory.REASON_MANUAL_APPROVAL_REQUIRED,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                new BigDecimal("10.00"),
                RateSource.API);
    }

    private static final class NoOpPublisher implements ManualDecisionPublisher {
        @Override
        public void start() {
        }

        @Override
        public void publish(String routingKey, InvoiceEvent event) {
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeConnectionProvider
            implements RabbitMqPendingApprovalConsumer.ConsumerConnectionProvider {
        private final FakeConnection connection = new FakeConnection();

        @Override
        public RabbitMqPendingApprovalConsumer.ConsumerConnection newConnection() {
            return connection;
        }
    }

    private static final class FakeConnection implements RabbitMqPendingApprovalConsumer.ConsumerConnection {
        private final FakeChannel channel = new FakeChannel();

        @Override
        public RabbitMqPendingApprovalConsumer.ConsumerChannel createChannel() {
            return channel;
        }

        @Override
        public void close(int timeoutMs) {
        }
    }

    private static final class FakeChannel implements RabbitMqPendingApprovalConsumer.ConsumerChannel {
        private String exchangeName;
        private String exchangeType;
        private boolean exchangeDurable;
        private String queueName;
        private boolean queueDurable;
        private boolean queueExclusive;
        private boolean queueAutoDelete;
        private String bindingKey;
        private int prefetch;
        private boolean autoAck;
        private int ackCount;
        private int rejectCount;
        private boolean lastRejectRequeue;
        private RabbitMqPendingApprovalConsumer.ConsumerDeliveryCallback deliveryCallback;

        @Override
        public void exchangeDeclare(
                String exchangeName,
                String exchangeType,
                boolean durable,
                boolean autoDelete,
                boolean internal) {
            this.exchangeName = exchangeName;
            this.exchangeType = exchangeType;
            this.exchangeDurable = durable;
        }

        @Override
        public void queueDeclare(String queueName, boolean durable, boolean exclusive, boolean autoDelete) {
            this.queueName = queueName;
            this.queueDurable = durable;
            this.queueExclusive = exclusive;
            this.queueAutoDelete = autoDelete;
        }

        @Override
        public void queueBind(String queueName, String exchangeName, String routingKey) {
            this.bindingKey = routingKey;
        }

        @Override
        public void basicQos(int prefetch) {
            this.prefetch = prefetch;
        }

        @Override
        public String basicConsume(
                String queueName,
                boolean autoAck,
                RabbitMqPendingApprovalConsumer.ConsumerDeliveryCallback deliveryCallback,
                RabbitMqPendingApprovalConsumer.ConsumerCancelCallback cancelCallback) {
            this.autoAck = autoAck;
            this.deliveryCallback = deliveryCallback;
            return "consumer-tag";
        }

        @Override
        public void basicAck(long deliveryTag, boolean multiple) {
            ackCount++;
        }

        @Override
        public void basicReject(long deliveryTag, boolean requeue) {
            rejectCount++;
            lastRejectRequeue = requeue;
        }

        @Override
        public void basicNack(long deliveryTag, boolean multiple, boolean requeue) {
            rejectCount++;
            lastRejectRequeue = requeue;
        }

        @Override
        public void basicCancel(String consumerTag) {
        }

        @Override
        public void close() {
        }

        private void deliver(byte[] body, String routingKey, long deliveryTag) throws IOException {
            deliveryCallback.handle(new RabbitMqPendingApprovalConsumer.ConsumerDelivery(
                    deliveryTag,
                    routingKey,
                    false,
                    body,
                    "message-pending"));
        }
    }
}
