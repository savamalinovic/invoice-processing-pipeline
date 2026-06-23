package org.unibl.etf.invoice.approval.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class RabbitMqEnrichedInvoiceConsumerTest {
    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class,
                () -> consumer(event -> {
                }, null, new FakeConnectionProvider()));
        assertThrows(NullPointerException.class,
                () -> consumer(null, new InvoiceEventJsonCodec(), new FakeConnectionProvider()));
        assertThrows(NullPointerException.class,
                () -> consumer(event -> {
                }, new InvoiceEventJsonCodec(), null));
    }

    @Test
    void startAfterCloseIsRejectedAndRepeatedCloseIsSafe() {
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> {
                },
                new InvoiceEventJsonCodec(),
                new FakeConnectionProvider());

        consumer.close();
        consumer.close();

        assertThrows(ApprovalConsumerException.class, consumer::start);
    }

    @Test
    void startDeclaresApprovalOwnedTopologyAndRegistersConsumer() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> {
                },
                new InvoiceEventJsonCodec(),
                provider);

        consumer.start();

        FakeChannel channel = provider.connection.channels.getFirst();
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE, channel.exchangeName);
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE_TYPE, channel.exchangeType);
        assertTrue(channel.exchangeDurable);
        assertEquals(RabbitMqTopology.QUEUE_APPROVAL_ENRICHED, channel.queueName);
        assertTrue(channel.queueDurable);
        assertFalse(channel.queueExclusive);
        assertFalse(channel.queueAutoDelete);
        assertEquals(RabbitMqTopology.ROUTING_ENRICHED, channel.bindingRoutingKey);
        assertEquals(10, channel.prefetch);
        assertFalse(channel.autoAck);
        assertEquals(RabbitMqTopology.QUEUE_APPROVAL_ENRICHED, channel.consumedQueue);
    }

    @Test
    void validDeliveryInvokesHandlerAndAcknowledges() throws Exception {
        AtomicInteger handled = new AtomicInteger();
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> handled.incrementAndGet(),
                new InvoiceEventJsonCodec(),
                provider);
        consumer.start();
        FakeChannel channel = provider.connection.channels.getFirst();

        channel.deliver(delivery(validEvent()));

        assertEquals(1, handled.get());
        assertEquals(1, channel.ackCount);
        assertEquals(0, channel.rejectCount);
        assertEquals(0, channel.nackCount);
    }

    @Test
    void malformedOrIncompatibleDeliveriesAreRejectedWithoutHandler() throws Exception {
        assertRejectedBeforeHandler(deliveryWithBody("not json".getBytes()));
        assertRejectedBeforeHandler(new RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery(
                1L,
                RabbitMqTopology.ROUTING_APPROVED,
                false,
                new InvoiceEventJsonCodec().serialize(validEvent()),
                "message-1"));
        InvoiceEvent wrongStatus = validEvent();
        wrongStatus.setStatus(InvoiceStatus.APPROVED);
        assertRejectedBeforeHandler(delivery(wrongStatus));
        InvoiceEvent missingMessageId = validEvent();
        missingMessageId.setMessageId("   ");
        assertRejectedBeforeHandler(delivery(missingMessageId));
        InvoiceEvent missingInvoice = validEvent();
        missingInvoice.setInvoice(null);
        assertRejectedBeforeHandler(delivery(missingInvoice));
        InvoiceEvent blankInvoiceId = validEvent();
        blankInvoiceId.getInvoice().setId("   ");
        assertRejectedBeforeHandler(delivery(blankInvoiceId));
    }

    @Test
    void temporaryHandlerFailureNacksWithRequeue() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> {
                    throw new ApprovalEventHandlingException("temporary", true);
                },
                new InvoiceEventJsonCodec(),
                provider);
        consumer.start();
        FakeChannel channel = provider.connection.channels.getFirst();

        channel.deliver(delivery(validEvent()));

        assertEquals(1, channel.nackCount);
        assertTrue(channel.lastNackRequeue);
        assertEquals(0, channel.ackCount);
    }

    @Test
    void permanentHandlerFailureRejectsWithoutRequeue() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> {
                    throw new ApprovalEventHandlingException("permanent", false);
                },
                new InvoiceEventJsonCodec(),
                provider);
        consumer.start();
        FakeChannel channel = provider.connection.channels.getFirst();

        channel.deliver(delivery(validEvent()));

        assertEquals(1, channel.rejectCount);
        assertFalse(channel.lastRejectRequeue);
        assertEquals(0, channel.ackCount);
    }

    @Test
    void unexpectedHandlerFailureNacksWithRequeue() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> {
                    throw new IllegalStateException("boom");
                },
                new InvoiceEventJsonCodec(),
                provider);
        consumer.start();
        FakeChannel channel = provider.connection.channels.getFirst();

        channel.deliver(delivery(validEvent()));

        assertEquals(1, channel.nackCount);
        assertTrue(channel.lastNackRequeue);
    }

    @Test
    void closeCancelsConsumersAndClosesConnection() throws Exception {
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> {
                },
                new InvoiceEventJsonCodec(),
                provider);
        consumer.start();

        consumer.close();

        FakeChannel channel = provider.connection.channels.getFirst();
        assertEquals("consumer-1", channel.cancelledConsumerTag);
        assertTrue(channel.closed);
        assertTrue(provider.connection.closed);
    }

    private static void assertRejectedBeforeHandler(RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery delivery)
            throws Exception {
        AtomicInteger handled = new AtomicInteger();
        FakeConnectionProvider provider = new FakeConnectionProvider();
        RabbitMqEnrichedInvoiceConsumer consumer = consumer(
                event -> handled.incrementAndGet(),
                new InvoiceEventJsonCodec(),
                provider);
        consumer.start();
        FakeChannel channel = provider.connection.channels.getFirst();

        channel.deliver(delivery);

        assertEquals(0, handled.get());
        assertEquals(1, channel.rejectCount);
        assertFalse(channel.lastRejectRequeue);
    }

    private static RabbitMqEnrichedInvoiceConsumer consumer(
            EnrichedInvoiceHandler handler,
            InvoiceEventJsonCodec codec,
            RabbitMqEnrichedInvoiceConsumer.ConsumerConnectionProvider provider) {
        return new RabbitMqEnrichedInvoiceConsumer(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_APPROVAL_ENRICHED,
                RabbitMqTopology.ROUTING_ENRICHED,
                10,
                1,
                5000,
                handler,
                codec,
                provider);
    }

    private static RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery delivery(InvoiceEvent event) throws Exception {
        return new RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery(
                1L,
                RabbitMqTopology.ROUTING_ENRICHED,
                false,
                new InvoiceEventJsonCodec().serialize(event),
                event.getMessageId());
    }

    private static RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery deliveryWithBody(byte[] body) {
        return new RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery(
                1L,
                RabbitMqTopology.ROUTING_ENRICHED,
                false,
                body,
                "message-1");
    }

    private static InvoiceEvent validEvent() {
        return new InvoiceEvent(
                "message-1",
                "2026-06-22T12:00:00Z",
                InvoiceStatus.ENRICHED,
                invoice(),
                List.of(),
                null,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                new BigDecimal("10.00"),
                RateSource.API);
    }

    private static final class FakeConnectionProvider
            implements RabbitMqEnrichedInvoiceConsumer.ConsumerConnectionProvider {
        private final FakeConnection connection = new FakeConnection();

        @Override
        public RabbitMqEnrichedInvoiceConsumer.ConsumerConnection newConnection() {
            return connection;
        }
    }

    private static final class FakeConnection implements RabbitMqEnrichedInvoiceConsumer.ConsumerConnection {
        private final List<FakeChannel> channels = new java.util.ArrayList<>();
        private boolean closed;

        @Override
        public RabbitMqEnrichedInvoiceConsumer.ConsumerChannel createChannel() {
            FakeChannel channel = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close(int timeoutMs) {
            closed = true;
        }
    }

    private static final class FakeChannel implements RabbitMqEnrichedInvoiceConsumer.ConsumerChannel {
        private String exchangeName;
        private String exchangeType;
        private boolean exchangeDurable;
        private String queueName;
        private boolean queueDurable;
        private boolean queueExclusive;
        private boolean queueAutoDelete;
        private String bindingRoutingKey;
        private int prefetch;
        private String consumedQueue;
        private boolean autoAck;
        private RabbitMqEnrichedInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback;
        private String cancelledConsumerTag;
        private boolean closed;
        private int ackCount;
        private int rejectCount;
        private boolean lastRejectRequeue;
        private int nackCount;
        private boolean lastNackRequeue;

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
            this.bindingRoutingKey = routingKey;
        }

        @Override
        public void basicQos(int prefetch) {
            this.prefetch = prefetch;
        }

        @Override
        public String basicConsume(
                String queueName,
                boolean autoAck,
                RabbitMqEnrichedInvoiceConsumer.ConsumerDeliveryCallback deliveryCallback,
                RabbitMqEnrichedInvoiceConsumer.ConsumerCancelCallback cancelCallback) {
            this.consumedQueue = queueName;
            this.autoAck = autoAck;
            this.deliveryCallback = deliveryCallback;
            return "consumer-1";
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
            nackCount++;
            lastNackRequeue = requeue;
        }

        @Override
        public void basicCancel(String consumerTag) {
            cancelledConsumerTag = consumerTag;
        }

        @Override
        public void close() {
            closed = true;
        }

        private void deliver(RabbitMqEnrichedInvoiceConsumer.ConsumerDelivery delivery) throws IOException {
            deliveryCallback.handle(delivery);
        }
    }
}
