package org.unibl.etf.invoice.aggregator.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.aggregator.notification.ApprovedInvoiceNotificationFactory;
import org.unibl.etf.invoice.aggregator.notification.InvoiceNotificationException;
import org.unibl.etf.invoice.aggregator.notification.InvoiceNotificationSender;
import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

class NotifyingAggregatorEventProcessorTest {
    private final ApprovedInvoiceNotificationFactory factory = new ApprovedInvoiceNotificationFactory(
            Clock.fixed(Instant.parse("2026-06-23T10:15:30Z"), ZoneOffset.UTC));

    @Test
    void createdApprovedSendsOnceAndReturnsDelegateResult() throws Exception {
        AggregationResult result = new AggregationResult(AggregationOutcome.CREATED, null, record(InvoiceStatus.APPROVED));
        RecordingSender sender = new RecordingSender(null);
        NotifyingAggregatorEventProcessor processor = processor(result, sender);

        AggregationResult actual = processor.process(new InvoiceEvent());

        assertSame(result, actual);
        assertEquals(1, sender.notifications.size());
        assertEquals("INV-1", sender.notifications.getFirst().getInvoiceId());
    }

    @Test
    void updatedTransitionToApprovedSendsButApprovedToApprovedDoesNot() throws Exception {
        RecordingSender sender = new RecordingSender(null);
        processor(new AggregationResult(
                AggregationOutcome.UPDATED,
                record(InvoiceStatus.PENDING_APPROVAL),
                record(InvoiceStatus.APPROVED)), sender)
                .process(new InvoiceEvent());

        processor(new AggregationResult(
                AggregationOutcome.UPDATED,
                record(InvoiceStatus.APPROVED),
                record(InvoiceStatus.APPROVED)), sender)
                .process(new InvoiceEvent());

        assertEquals(1, sender.notifications.size());
    }

    @Test
    void nonApprovedDuplicateStaleAndNoChangeDoNotSend() throws Exception {
        for (AggregationResult result : List.of(
                new AggregationResult(AggregationOutcome.CREATED, null, record(InvoiceStatus.ENRICHED)),
                new AggregationResult(AggregationOutcome.DUPLICATE, null, null),
                new AggregationResult(AggregationOutcome.STALE, record(InvoiceStatus.ENRICHED),
                        record(InvoiceStatus.ENRICHED)),
                new AggregationResult(AggregationOutcome.NO_CHANGE, record(InvoiceStatus.APPROVED),
                        record(InvoiceStatus.APPROVED)))) {
            RecordingSender sender = new RecordingSender(null);
            processor(result, sender).process(new InvoiceEvent());
            assertEquals(0, sender.notifications.size());
        }
    }

    @Test
    void delegateFailurePreventsNotificationAndNotificationFailureDoesNotFailAggregation() throws Exception {
        RecordingSender sender = new RecordingSender(null);
        AggregatorEventProcessingException failure = new AggregatorEventProcessingException("failed", true);
        NotifyingAggregatorEventProcessor failingProcessor = new NotifyingAggregatorEventProcessor(
                event -> {
                    throw failure;
                },
                factory,
                sender);

        assertSame(failure, assertThrows(AggregatorEventProcessingException.class,
                () -> failingProcessor.process(new InvoiceEvent())));
        assertEquals(0, sender.notifications.size());

        AggregationResult result = new AggregationResult(AggregationOutcome.CREATED, null, record(InvoiceStatus.APPROVED));
        AggregationResult actual = processor(result, new RecordingSender(new InvoiceNotificationException("boom")))
                .process(new InvoiceEvent());
        assertSame(result, actual);
    }

    private NotifyingAggregatorEventProcessor processor(AggregationResult result, RecordingSender sender) {
        return new NotifyingAggregatorEventProcessor(event -> result, factory, sender);
    }

    private static AggregatedInvoiceRecord record(InvoiceStatus status) {
        return new AggregatedInvoiceRecord(
                "INV-1",
                new Invoice(
                        "INV-1",
                        new Client("Acme International", "jib-123", "billing@example.com"),
                        LocalDate.of(2026, 6, 23),
                        "EUR",
                        List.of(new InvoiceItem("Service", BigDecimal.ONE, new BigDecimal("123.45"))),
                        new BigDecimal("123.45"),
                        RateSource.API),
                status,
                List.of(),
                "processed",
                0,
                "msg-1",
                "2026-06-23T10:00:00Z",
                "2026-06-23T10:01:00Z",
                1L);
    }

    private static final class RecordingSender implements InvoiceNotificationSender {
        private final List<ApprovedInvoiceNotification> notifications = new ArrayList<>();
        private final InvoiceNotificationException failure;

        private RecordingSender(InvoiceNotificationException failure) {
            this.failure = failure;
        }

        @Override
        public void start() {
        }

        @Override
        public void send(ApprovedInvoiceNotification notification) throws InvoiceNotificationException {
            if (failure != null) {
                throw failure;
            }
            notifications.add(notification);
        }

        @Override
        public void close() {
        }
    }
}
