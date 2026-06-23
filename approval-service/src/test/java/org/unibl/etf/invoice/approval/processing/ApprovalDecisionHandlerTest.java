package org.unibl.etf.invoice.approval.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.approval.messaging.ApprovalEventHandlingException;
import org.unibl.etf.invoice.approval.messaging.ApprovalEventPublisher;
import org.unibl.etf.invoice.approval.messaging.ApprovalEventPublishingException;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class ApprovalDecisionHandlerTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-22T12:15:30Z");
    private static final BigDecimal THRESHOLD = new BigDecimal("100.00");

    @Test
    void totalBelowThresholdPublishesApproved() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        ApprovalDecisionHandler handler = handler(publisher);

        handler.handle(event(new BigDecimal("99.99")));

        PublishedRecord record = publisher.records.getFirst();
        assertEquals(RabbitMqTopology.ROUTING_APPROVED, record.routingKey());
        assertEquals(InvoiceStatus.APPROVED, record.event().getStatus());
        assertEquals(ApprovalEventFactory.REASON_AUTO_APPROVED, record.event().getReason());
    }

    @Test
    void totalExactlyThresholdPublishesApproved() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();

        handler(publisher).handle(event(new BigDecimal("100.00")));

        assertEquals(RabbitMqTopology.ROUTING_APPROVED, publisher.records.getFirst().routingKey());
    }

    @Test
    void numericallyEqualDifferentScalePublishesApproved() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();

        handler(publisher).handle(event(new BigDecimal("100.0")));

        assertEquals(RabbitMqTopology.ROUTING_APPROVED, publisher.records.getFirst().routingKey());
    }

    @Test
    void totalAboveThresholdPublishesPendingApproval() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();

        handler(publisher).handle(event(new BigDecimal("100.01")));

        PublishedRecord record = publisher.records.getFirst();
        assertEquals(RabbitMqTopology.ROUTING_PENDING_APPROVAL, record.routingKey());
        assertEquals(InvoiceStatus.PENDING_APPROVAL, record.event().getStatus());
        assertEquals(ApprovalEventFactory.REASON_MANUAL_APPROVAL_REQUIRED, record.event().getReason());
    }

    @Test
    void handlerReturnsOnlyAfterPublisherCompletes() throws Exception {
        BlockingPublisher publisher = new BlockingPublisher();
        ApprovalDecisionHandler handler = handler(publisher);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> future = executor.submit(() -> handleUnchecked(handler, event(new BigDecimal("20.00"))));
            assertTrue(publisher.publishStarted.await(1, TimeUnit.SECONDS));
            assertFalse(future.isDone());
            publisher.release.countDown();
            future.get(1, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void permanentInputFailuresRejectWithoutRequeue() throws Exception {
        assertPermanent(null);
        assertPermanent(event(InvoiceStatus.VALIDATED, new BigDecimal("20.00"), RateSource.API));
        InvoiceEvent missingInvoice = event(new BigDecimal("20.00"));
        missingInvoice.setInvoice(null);
        assertPermanent(missingInvoice);
        InvoiceEvent blankId = event(new BigDecimal("20.00"));
        blankId.getInvoice().setId("   ");
        assertPermanent(blankId);
        InvoiceEvent nullTotal = event(new BigDecimal("20.00"));
        nullTotal.getInvoice().setTotalBam(null);
        assertPermanent(nullTotal);
        assertPermanent(event(BigDecimal.ZERO));
        assertPermanent(event(new BigDecimal("-0.01")));
        assertPermanent(event(InvoiceStatus.ENRICHED, new BigDecimal("20.00"), null));
        InvoiceEvent negativeRetry = event(new BigDecimal("20.00"));
        setRetryCountField(negativeRetry, -1);
        assertPermanent(negativeRetry);
    }

    @Test
    void publisherFailuresRequestSourceRequeueAndPreserveCause() {
        assertPublisherFailureRequeues(RabbitMqTopology.ROUTING_APPROVED, event(new BigDecimal("20.00")));
        assertPublisherFailureRequeues(RabbitMqTopology.ROUTING_PENDING_APPROVAL, event(new BigDecimal("200.00")));
    }

    @Test
    void publisherFailureDoesNotAttemptSecondPublication() {
        RecordingPublisher publisher = new RecordingPublisher();
        publisher.failRoutingKey = RabbitMqTopology.ROUTING_APPROVED;

        assertThrows(ApprovalEventHandlingException.class, () -> handler(publisher).handle(event(new BigDecimal("20"))));

        assertEquals(1, publisher.attempts);
    }

    @Test
    void invoiceDataIsNotMutated() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        InvoiceEvent incoming = event(new BigDecimal("75.00"));
        Invoice before = new Invoice(
                incoming.getInvoice().getId(),
                incoming.getInvoice().getClient(),
                incoming.getInvoice().getDate(),
                incoming.getInvoice().getCurrency(),
                incoming.getInvoice().getItems(),
                incoming.getInvoice().getTotalBam(),
                incoming.getInvoice().getRateSource());

        handler(publisher).handle(incoming);

        assertEquals(before, incoming.getInvoice());
        assertSame(incoming.getInvoice(), publisher.records.getFirst().event().getInvoice());
    }

    @Test
    void handlerCanProcessMultipleInvoicesConcurrently() throws Exception {
        RecordingPublisher publisher = new RecordingPublisher();
        ApprovalDecisionHandler handler = handler(publisher);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = List.of(
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-1", new BigDecimal("10")))),
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-2", new BigDecimal("110")))),
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-3", new BigDecimal("50")))),
                    executor.submit(() -> handleUnchecked(handler, eventWithId("INV-4", new BigDecimal("500")))));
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

    private static void assertPublisherFailureRequeues(String failingRoutingKey, InvoiceEvent event) {
        RecordingPublisher publisher = new RecordingPublisher();
        publisher.failRoutingKey = failingRoutingKey;
        ApprovalDecisionHandler handler = handler(publisher);

        ApprovalEventHandlingException exception = assertThrows(ApprovalEventHandlingException.class,
                () -> handler.handle(event));

        assertTrue(exception.shouldRequeue());
        assertInstanceOf(ApprovalEventPublishingException.class, exception.getCause());
    }

    private static void assertPermanent(InvoiceEvent event) {
        ApprovalEventHandlingException exception = assertThrows(ApprovalEventHandlingException.class,
                () -> handler(new RecordingPublisher()).handle(event));

        assertFalse(exception.shouldRequeue());
    }

    private static ApprovalDecisionHandler handler(ApprovalEventPublisher publisher) {
        AtomicInteger sequence = new AtomicInteger();
        ApprovalEventFactory eventFactory = new ApprovalEventFactory(
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                () -> "new-message-" + sequence.incrementAndGet());
        return new ApprovalDecisionHandler(eventFactory, publisher, THRESHOLD);
    }

    private static InvoiceEvent event(BigDecimal totalBam) {
        return event(InvoiceStatus.ENRICHED, totalBam, RateSource.API);
    }

    private static InvoiceEvent event(InvoiceStatus status, BigDecimal totalBam, RateSource rateSource) {
        return new InvoiceEvent(
                "incoming-message",
                "2026-06-22T12:00:00Z",
                status,
                invoice("INV-1", totalBam, rateSource),
                List.of(),
                null,
                0);
    }

    private static InvoiceEvent eventWithId(String invoiceId, BigDecimal totalBam) {
        InvoiceEvent event = event(totalBam);
        event.getInvoice().setId(invoiceId);
        return event;
    }

    private static Invoice invoice(String invoiceId, BigDecimal totalBam, RateSource rateSource) {
        return new Invoice(
                invoiceId,
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                totalBam,
                rateSource);
    }

    private static void setRetryCountField(InvoiceEvent event, int retryCount) throws Exception {
        Field field = InvoiceEvent.class.getDeclaredField("retryCount");
        field.setAccessible(true);
        field.setInt(event, retryCount);
    }

    private static void handleUnchecked(ApprovalDecisionHandler handler, InvoiceEvent event) {
        try {
            handler.handle(event);
        } catch (ApprovalEventHandlingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static class RecordingPublisher implements ApprovalEventPublisher {
        private final CopyOnWriteArrayList<PublishedRecord> records = new CopyOnWriteArrayList<>();
        private String failRoutingKey;
        private volatile int attempts;

        @Override
        public void start() {
        }

        @Override
        public void publish(String routingKey, InvoiceEvent event) throws ApprovalEventPublishingException {
            attempts++;
            if (Objects.equals(routingKey, failRoutingKey)) {
                throw new ApprovalEventPublishingException("publish failed");
            }
            records.add(new PublishedRecord(routingKey, event));
        }

        @Override
        public void close() {
        }
    }

    private static final class BlockingPublisher extends RecordingPublisher {
        private final CountDownLatch publishStarted = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void publish(String routingKey, InvoiceEvent event) throws ApprovalEventPublishingException {
            publishStarted.countDown();
            try {
                if (!release.await(2, TimeUnit.SECONDS)) {
                    throw new ApprovalEventPublishingException("timed out waiting for test release");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ApprovalEventPublishingException("interrupted", e);
            }
            super.publish(routingKey, event);
        }
    }

    private record PublishedRecord(String routingKey, InvoiceEvent event) {
    }
}
