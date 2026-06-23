package org.unibl.etf.invoice.enrichment.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.enrichment.messaging.EnrichmentEventPublisher;
import org.unibl.etf.invoice.enrichment.messaging.InvoiceEventHandlingException;
import org.unibl.etf.invoice.enrichment.messaging.InvoiceEventPublishingException;
import org.unibl.etf.invoice.enrichment.rate.ExchangeRateException;
import org.unibl.etf.invoice.enrichment.rate.ExchangeRateProvider;
import org.unibl.etf.invoice.enrichment.rate.ExchangeRateQuote;

class EnrichmentInvoiceEventHandlerTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-22T12:15:30Z");

    @Test
    void successfulInitialProcessingPublishesEnrichedEvent() throws Exception {
        FakeRateProvider rateProvider = FakeRateProvider.success(new BigDecimal("1.95583"), RateSource.API);
        RecordingPublisher publisher = new RecordingPublisher();
        EnrichmentInvoiceEventHandler handler = handler(rateProvider, publisher);
        InvoiceEvent incoming = event(InvoiceStatus.VALIDATED, 0, " eur ");

        handler.handle(incoming);

        assertEquals("EUR", rateProvider.lastCurrency);
        assertEquals("EUR", incoming.getInvoice().getCurrency());
        assertEquals(new BigDecimal("19.95"), incoming.getInvoice().getTotalBam());
        assertEquals(RateSource.API, incoming.getInvoice().getRateSource());
        assertEquals(1, publisher.records.size());
        PublishedRecord published = publisher.records.getFirst();
        assertEquals(RabbitMqTopology.ROUTING_ENRICHED, published.routingKey());
        assertEquals(InvoiceStatus.ENRICHED, published.event().getStatus());
        assertEquals(0, published.event().getRetryCount());
        assertNull(published.event().getReason());
    }

    @Test
    void successfulRetryPreservesRetryCountAndDoesNotPublishRetry() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        EnrichmentInvoiceEventHandler handler = handler(
                FakeRateProvider.success(new BigDecimal("2.00"), RateSource.CACHE),
                publisher);
        InvoiceEvent incoming = event(InvoiceStatus.RETRY, 2, "usd");
        incoming.getInvoice().setTotalBam(new BigDecimal("999"));
        incoming.getInvoice().setRateSource(RateSource.API);

        handler.handle(incoming);

        assertEquals(1, publisher.records.size());
        assertEquals(RabbitMqTopology.ROUTING_ENRICHED, publisher.records.getFirst().routingKey());
        assertEquals(2, publisher.records.getFirst().event().getRetryCount());
        assertEquals(new BigDecimal("20.40"), incoming.getInvoice().getTotalBam());
        assertEquals(RateSource.CACHE, incoming.getInvoice().getRateSource());
    }

    @Test
    void initialRateFailurePublishesRetryCountOne() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        EnrichmentInvoiceEventHandler handler = handler(FakeRateProvider.failure(), publisher);
        InvoiceEvent incoming = event(InvoiceStatus.VALIDATED, 0, "eur");

        handler.handle(incoming);

        assertNull(incoming.getInvoice().getTotalBam());
        assertNull(incoming.getInvoice().getRateSource());
        PublishedRecord published = publisher.records.getFirst();
        assertEquals(RabbitMqTopology.ROUTING_RETRY, published.routingKey());
        assertEquals(InvoiceStatus.RETRY, published.event().getStatus());
        assertEquals(1, published.event().getRetryCount());
        assertEquals(EnrichmentEventFactory.REASON_RATE_UNAVAILABLE, published.event().getReason());
    }

    @Test
    void retryFailuresProgressUntilFailedAtMaximum() throws Exception {
        assertRetryFailurePublishes(1, RabbitMqTopology.ROUTING_RETRY, InvoiceStatus.RETRY, 2);
        assertRetryFailurePublishes(2, RabbitMqTopology.ROUTING_RETRY, InvoiceStatus.RETRY, 3);
        assertRetryFailurePublishes(3, RabbitMqTopology.ROUTING_FAILED, InvoiceStatus.FAILED, 3);
    }

    @Test
    void publisherFailuresRequestSourceRequeue() {
        assertPublisherFailureRequeues(RabbitMqTopology.ROUTING_ENRICHED, event(InvoiceStatus.VALIDATED, 0, "eur"),
                FakeRateProvider.success(new BigDecimal("1.00"), RateSource.API));
        assertPublisherFailureRequeues(RabbitMqTopology.ROUTING_RETRY, event(InvoiceStatus.VALIDATED, 0, "eur"),
                FakeRateProvider.failure());
        assertPublisherFailureRequeues(RabbitMqTopology.ROUTING_FAILED, event(InvoiceStatus.RETRY, 3, "eur"),
                FakeRateProvider.failure());
    }

    @Test
    void permanentInputFailuresRejectWithoutRequeue() {
        assertPermanent(event(InvoiceStatus.REJECTED, 0, "eur"));
        assertPermanent(event(InvoiceStatus.VALIDATED, 1, "eur"));
        assertPermanent(event(InvoiceStatus.RETRY, 0, "eur"));
        InvoiceEvent missingInvoice = event(InvoiceStatus.VALIDATED, 0, "eur");
        missingInvoice.setInvoice(null);
        assertPermanent(missingInvoice);
        InvoiceEvent blankId = event(InvoiceStatus.VALIDATED, 0, "eur");
        blankId.getInvoice().setId("   ");
        assertPermanent(blankId);
        InvoiceEvent blankCurrency = event(InvoiceStatus.VALIDATED, 0, "eur");
        blankCurrency.getInvoice().setCurrency("   ");
        assertPermanent(blankCurrency);
        InvoiceEvent invalidItems = event(InvoiceStatus.VALIDATED, 0, "eur");
        invalidItems.getInvoice().setItems(List.of(new InvoiceItem("Bad", BigDecimal.ZERO, BigDecimal.ONE)));
        assertPermanent(invalidItems);
    }

    @Test
    void retryFailureClearsStaleEnrichmentFieldsBeforePublishingRetryOrFailed() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        EnrichmentInvoiceEventHandler handler = handler(FakeRateProvider.failure(), publisher);
        InvoiceEvent incoming = event(InvoiceStatus.RETRY, 1, "eur");
        incoming.getInvoice().setTotalBam(new BigDecimal("999"));
        incoming.getInvoice().setRateSource(RateSource.API);

        handler.handle(incoming);

        assertNull(publisher.records.getFirst().event().getInvoice().getTotalBam());
        assertNull(publisher.records.getFirst().event().getInvoice().getRateSource());
    }

    @Test
    void handlerCanProcessMultipleEventsConcurrently() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        EnrichmentInvoiceEventHandler handler = handler(
                FakeRateProvider.success(new BigDecimal("1.00"), RateSource.API),
                publisher);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = List.of(
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-1"))),
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-2"))),
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-3"))),
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-4"))));
            for (Future<?> future : futures) {
                future.get(2, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(4, publisher.records.size());
        assertEquals(4, publisher.records.stream()
                .map(record -> record.event().getInvoice().getId())
                .distinct()
                .count());
    }

    private static void assertRetryFailurePublishes(
            int incomingRetryCount,
            String expectedRoutingKey,
            InvoiceStatus expectedStatus,
            int expectedRetryCount) throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        EnrichmentInvoiceEventHandler handler = handler(FakeRateProvider.failure(), publisher);

        handler.handle(event(InvoiceStatus.RETRY, incomingRetryCount, "eur"));

        PublishedRecord published = publisher.records.getFirst();
        assertEquals(expectedRoutingKey, published.routingKey());
        assertEquals(expectedStatus, published.event().getStatus());
        assertEquals(expectedRetryCount, published.event().getRetryCount());
        assertEquals(EnrichmentEventFactory.REASON_RATE_UNAVAILABLE, published.event().getReason());
    }

    private static void assertPublisherFailureRequeues(
            String failingRoutingKey,
            InvoiceEvent event,
            FakeRateProvider rateProvider) {
        RecordingPublisher publisher = new RecordingPublisher();
        publisher.failRoutingKey = failingRoutingKey;
        EnrichmentInvoiceEventHandler handler = handler(rateProvider, publisher);

        InvoiceEventHandlingException exception = assertThrows(InvoiceEventHandlingException.class,
                () -> handler.handle(event));

        assertTrue(exception.shouldRequeue());
        assertInstanceOf(InvoiceEventPublishingException.class, exception.getCause());
    }

    private static void assertPermanent(InvoiceEvent event) {
        EnrichmentInvoiceEventHandler handler = handler(
                FakeRateProvider.success(new BigDecimal("1.00"), RateSource.API),
                new RecordingPublisher());

        InvoiceEventHandlingException exception = assertThrows(InvoiceEventHandlingException.class,
                () -> handler.handle(event));

        assertFalse(exception.shouldRequeue());
        assertInstanceOf(InvoiceEnrichmentException.class, exception.getCause());
    }

    private static EnrichmentInvoiceEventHandler handler(
            FakeRateProvider rateProvider,
            RecordingPublisher publisher) {
        return new EnrichmentInvoiceEventHandler(
                rateProvider,
                new InvoiceAmountCalculator(),
                eventFactory(),
                publisher,
                3,
                2);
    }

    private static EnrichmentEventFactory eventFactory() {
        AtomicInteger sequence = new AtomicInteger();
        return new EnrichmentEventFactory(
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                () -> "new-message-" + sequence.incrementAndGet());
    }

    private static InvoiceEvent event(InvoiceStatus status, int retryCount, String currency) {
        return new InvoiceEvent(
                "incoming-message",
                "2026-06-22T12:00:00Z",
                status,
                invoice("INV-1", currency),
                List.of(),
                null,
                retryCount);
    }

    private static InvoiceEvent eventWithId(String invoiceId) {
        InvoiceEvent event = event(InvoiceStatus.VALIDATED, 0, "eur");
        event.getInvoice().setId(invoiceId);
        return event;
    }

    private static Invoice invoice(String invoiceId, String currency) {
        return new Invoice(
                invoiceId,
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                currency,
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                null,
                null);
    }

    private static void handleUnchecked(EnrichmentInvoiceEventHandler handler, InvoiceEvent event) {
        try {
            handler.handle(event);
        } catch (InvoiceEventHandlingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class FakeRateProvider implements ExchangeRateProvider {
        private final BigDecimal rate;
        private final RateSource rateSource;
        private final boolean fail;
        private volatile String lastCurrency;

        private FakeRateProvider(BigDecimal rate, RateSource rateSource, boolean fail) {
            this.rate = rate;
            this.rateSource = rateSource;
            this.fail = fail;
        }

        private static FakeRateProvider success(BigDecimal rate, RateSource source) {
            return new FakeRateProvider(rate, source, false);
        }

        private static FakeRateProvider failure() {
            return new FakeRateProvider(null, null, true);
        }

        @Override
        public ExchangeRateQuote getRateToBam(String currency) throws ExchangeRateException {
            lastCurrency = currency;
            if (fail) {
                throw new ExchangeRateException("rate unavailable");
            }
            return new ExchangeRateQuote(currency, rate, rateSource);
        }
    }

    private static final class RecordingPublisher implements EnrichmentEventPublisher {
        private final CopyOnWriteArrayList<PublishedRecord> records = new CopyOnWriteArrayList<>();
        private String failRoutingKey;

        @Override
        public void start() {
        }

        @Override
        public void publish(String routingKey, InvoiceEvent event) throws InvoiceEventPublishingException {
            if (Objects.equals(routingKey, failRoutingKey)) {
                throw new InvoiceEventPublishingException("publish failed");
            }
            records.add(new PublishedRecord(routingKey, event));
        }

        @Override
        public void close() {
        }
    }

    private record PublishedRecord(String routingKey, InvoiceEvent event) {
    }
}
