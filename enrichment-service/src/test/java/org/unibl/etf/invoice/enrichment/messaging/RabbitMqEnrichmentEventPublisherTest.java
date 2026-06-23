package org.unibl.etf.invoice.enrichment.messaging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.rabbitmq.client.AMQP;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

class RabbitMqEnrichmentEventPublisherTest {
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private String previousRabbitMqPassword;

    @BeforeEach
    void saveSystemProperties() {
        previousRabbitMqPassword = System.getProperty(RABBITMQ_PASSWORD_KEY);
        System.clearProperty(RABBITMQ_PASSWORD_KEY);
    }

    @AfterEach
    void restoreSystemProperties() {
        if (previousRabbitMqPassword == null) {
            System.clearProperty(RABBITMQ_PASSWORD_KEY);
        } else {
            System.setProperty(RABBITMQ_PASSWORD_KEY, previousRabbitMqPassword);
        }
    }

    @Test
    void nullConstructorDependenciesAreRejected() {
        assertThrows(NullPointerException.class, () -> new RabbitMqEnrichmentEventPublisher(null));
        assertThrows(NullPointerException.class, () -> new RabbitMqEnrichmentEventPublisher(
                new EnrichmentConfig(),
                null,
                () -> new FakeConnection()));
        assertThrows(NullPointerException.class, () -> new RabbitMqEnrichmentEventPublisher(
                new EnrichmentConfig(),
                new InvoiceEventJsonCodec(),
                null));
    }

    @Test
    void publishBeforeStartIsRejected() {
        RabbitMqEnrichmentEventPublisher publisher = publisher(new FakeConnection());

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event(InvoiceStatus.ENRICHED)));
    }

    @Test
    void repeatedStartIsRejectedWhereTestable() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = publisher(new FakeConnection());

        publisher.start();

        assertThrows(InvoiceEventPublishingException.class, publisher::start);
    }

    @Test
    void startAfterCloseIsRejected() {
        RabbitMqEnrichmentEventPublisher publisher = publisher(new FakeConnection());

        publisher.close();

        assertThrows(InvoiceEventPublishingException.class, publisher::start);
    }

    @Test
    void repeatedCloseIsSafe() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqEnrichmentEventPublisher publisher = publisher(connection);
        publisher.start();

        assertDoesNotThrow(publisher::close);
        assertDoesNotThrow(publisher::close);

        assertEquals(1, connection.closeCount);
    }

    @Test
    void nullEventIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, null));
    }

    @Test
    void blankRoutingKeyIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish("   ", event(InvoiceStatus.ENRICHED)));
    }

    @Test
    void unsupportedRoutingKeyIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish("invoices.unknown", event(InvoiceStatus.ENRICHED)));
    }

    @Test
    void parserOwnedRoutingKeysAreRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event(InvoiceStatus.ENRICHED)));
        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_REJECTED, event(InvoiceStatus.FAILED)));
    }

    @Test
    void retryReadyRoutingKeyIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_RETRY_READY, event(InvoiceStatus.RETRY)));
    }

    @Test
    void enrichedWithWrongRoutingIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_RETRY, event(InvoiceStatus.ENRICHED)));
    }

    @Test
    void retryWithWrongRoutingIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_FAILED, event(InvoiceStatus.RETRY)));
    }

    @Test
    void failedWithWrongRoutingIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event(InvoiceStatus.FAILED)));
    }

    @Test
    void missingMessageIdIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.ENRICHED);
        event.setMessageId("   ");

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event));
    }

    @Test
    void missingTimestampIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.ENRICHED);
        event.setEventTimestamp(null);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event));
    }

    @Test
    void missingInvoiceIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.ENRICHED);
        event.setInvoice(null);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event));
    }

    @Test
    void enrichedWithoutTotalBamIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.ENRICHED);
        event.getInvoice().setTotalBam(null);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event));
    }

    @Test
    void enrichedWithoutRateSourceIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.ENRICHED);
        event.getInvoice().setRateSource(null);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED, event));
    }

    @Test
    void retryWithoutReasonIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.RETRY);
        event.setReason("   ");

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_RETRY, event));
    }

    @Test
    void retryWithRetryCountZeroIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.RETRY);
        event.setRetryCount(0);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_RETRY, event));
    }

    @Test
    void failedWithoutReasonIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.FAILED);
        event.setReason(null);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_FAILED, event));
    }

    @Test
    void failedWithRetryCountZeroIsRejected() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = startedPublisher();
        InvoiceEvent event = event(InvoiceStatus.FAILED);
        event.setRetryCount(0);

        assertThrows(InvoiceEventPublishingException.class,
                () -> publisher.publish(RabbitMqTopology.ROUTING_FAILED, event));
    }

    @Test
    void validRoutingStatusCombinationsPassLocalValidation() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqEnrichmentEventPublisher publisher = publisher(connection);
        publisher.start();

        assertDoesNotThrow(() -> publisher.publish(RabbitMqTopology.ROUTING_ENRICHED,
                event(InvoiceStatus.ENRICHED)));
        assertDoesNotThrow(() -> publisher.publish(RabbitMqTopology.ROUTING_RETRY,
                event(InvoiceStatus.RETRY)));
        assertDoesNotThrow(() -> publisher.publish(RabbitMqTopology.ROUTING_FAILED,
                event(InvoiceStatus.FAILED)));

        assertEquals(3, connection.publishChannels().size());
    }

    @Test
    void productionTopologyValuesComeFromRabbitMqTopology() throws Exception {
        FakeConnection connection = new FakeConnection();
        RabbitMqEnrichmentEventPublisher publisher = new RabbitMqEnrichmentEventPublisher(
                new EnrichmentConfig(),
                new InvoiceEventJsonCodec(),
                () -> connection);

        publisher.start();

        FakeChannel channel = connection.channels.getFirst();
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE, channel.exchangeName);
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE_TYPE, channel.exchangeType);
        assertTrue(channel.exchangeDurable);
        assertFalse(channel.exchangeAutoDelete);
        assertEquals(RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_DELAY, channel.queueDeclarations.get(0).queueName());
        assertEquals(RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY, channel.queueDeclarations.get(1).queueName());
        assertEquals(RabbitMqTopology.ROUTING_RETRY, channel.bindings.get(0).routingKey());
        assertEquals(RabbitMqTopology.ROUTING_RETRY_READY, channel.bindings.get(1).routingKey());
        assertEquals(10000, channel.queueDeclarations.get(0).arguments().get("x-message-ttl"));
        assertEquals(RabbitMqTopology.EVENTS_EXCHANGE,
                channel.queueDeclarations.get(0).arguments().get("x-dead-letter-exchange"));
        assertEquals(RabbitMqTopology.ROUTING_RETRY_READY,
                channel.queueDeclarations.get(0).arguments().get("x-dead-letter-routing-key"));
        assertTrue(channel.queueDeclarations.get(1).arguments().isEmpty());
    }

    @Test
    void passwordDoesNotAppearInDiagnostics() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-secret");
        EnrichmentConfig config = new EnrichmentConfig();
        RabbitMqEnrichmentEventPublisher publisher = new RabbitMqEnrichmentEventPublisher(
                config,
                new InvoiceEventJsonCodec(),
                () -> new FakeConnection());

        assertFalse(config.toString().contains("rabbit-secret"));
        assertFalse(publisher.toString().contains("rabbit-secret"));
    }

    private static RabbitMqEnrichmentEventPublisher startedPublisher() throws Exception {
        RabbitMqEnrichmentEventPublisher publisher = publisher(new FakeConnection());
        publisher.start();
        return publisher;
    }

    private static RabbitMqEnrichmentEventPublisher publisher(FakeConnection connection) {
        return new RabbitMqEnrichmentEventPublisher(
                "127.0.0.1",
                5672,
                "/invoice-processing",
                RabbitMqTopology.EVENTS_EXCHANGE,
                RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_DELAY,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY,
                RabbitMqTopology.ROUTING_ENRICHED,
                RabbitMqTopology.ROUTING_RETRY,
                RabbitMqTopology.ROUTING_FAILED,
                RabbitMqTopology.ROUTING_RETRY_READY,
                5000,
                10000,
                new InvoiceEventJsonCodec(),
                () -> connection);
    }

    private static InvoiceEvent event(InvoiceStatus status) {
        int retryCount = status == InvoiceStatus.RETRY || status == InvoiceStatus.FAILED ? 1 : 0;
        String reason = status == InvoiceStatus.RETRY || status == InvoiceStatus.FAILED ? "rate API unavailable" : null;
        return new InvoiceEvent(
                "message-1",
                "2026-06-22T12:15:30Z",
                status,
                invoice(),
                List.of(),
                reason,
                retryCount);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "BAM",
                List.of(new InvoiceItem("Item", BigDecimal.ONE, BigDecimal.TEN)),
                BigDecimal.TEN,
                RateSource.CACHE);
    }

    private static final class FakeConnection implements RabbitMqEnrichmentEventPublisher.PublisherConnection {
        private final List<FakeChannel> channels = new ArrayList<>();
        private int closeCount;

        @Override
        public RabbitMqEnrichmentEventPublisher.PublisherChannel createChannel() {
            FakeChannel channel = new FakeChannel();
            channels.add(channel);
            return channel;
        }

        @Override
        public void close() {
            closeCount++;
        }

        private List<FakeChannel> publishChannels() {
            return channels.subList(1, channels.size());
        }
    }

    private static final class FakeChannel implements RabbitMqEnrichmentEventPublisher.PublisherChannel {
        private String exchangeName;
        private String exchangeType;
        private boolean exchangeDurable;
        private boolean exchangeAutoDelete;
        private final List<QueueDeclaration> queueDeclarations = new ArrayList<>();
        private final List<Binding> bindings = new ArrayList<>();
        private int publishCount;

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
            this.exchangeAutoDelete = autoDelete;
        }

        @Override
        public void queueDeclare(
                String queueName,
                boolean durable,
                boolean exclusive,
                boolean autoDelete,
                Map<String, Object> arguments) {
            queueDeclarations.add(new QueueDeclaration(queueName, durable, exclusive, autoDelete, arguments));
        }

        @Override
        public void queueBind(String queueName, String exchangeName, String routingKey) {
            bindings.add(new Binding(queueName, exchangeName, routingKey));
        }

        @Override
        public void confirmSelect() {
        }

        @Override
        public void addReturnListener(Consumer<RabbitMqEnrichmentEventPublisher.ReturnedMessage> callback) {
        }

        @Override
        public void basicPublish(
                String exchangeName,
                String routingKey,
                boolean mandatory,
                AMQP.BasicProperties properties,
                byte[] body) {
            publishCount++;
        }

        @Override
        public void waitForConfirmsOrDie(long timeoutMs) {
        }

        @Override
        public void close() throws IOException {
        }
    }

    private record QueueDeclaration(
            String queueName,
            boolean durable,
            boolean exclusive,
            boolean autoDelete,
            Map<String, Object> arguments) {
    }

    private record Binding(String queueName, String exchangeName, String routingKey) {
    }
}
