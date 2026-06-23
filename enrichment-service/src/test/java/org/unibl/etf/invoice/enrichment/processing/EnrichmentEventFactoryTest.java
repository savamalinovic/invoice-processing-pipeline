package org.unibl.etf.invoice.enrichment.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Invoice;

class EnrichmentEventFactoryTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-22T12:15:30Z");

    @Test
    void createsEnrichedEventFields() {
        EnrichmentEventFactory factory = factory("new-message");
        InvoiceEvent incoming = incoming(InvoiceStatus.RETRY, 2);

        InvoiceEvent event = factory.createEnrichedEvent(incoming);

        assertEquals("new-message", event.getMessageId());
        assertNotEquals(incoming.getMessageId(), event.getMessageId());
        assertEquals(FIXED_INSTANT.toString(), event.getEventTimestamp());
        assertEquals(InvoiceStatus.ENRICHED, event.getStatus());
        assertEquals(incoming.getInvoice(), event.getInvoice());
        assertTrue(event.getValidationErrors().isEmpty());
        assertEquals(null, event.getReason());
        assertEquals(2, event.getRetryCount());
    }

    @Test
    void createsRetryEventFields() {
        InvoiceEvent event = factory("retry-message").createRetryEvent(incoming(InvoiceStatus.VALIDATED, 0), 1);

        assertEquals("retry-message", event.getMessageId());
        assertEquals(FIXED_INSTANT.toString(), event.getEventTimestamp());
        assertEquals(InvoiceStatus.RETRY, event.getStatus());
        assertEquals(EnrichmentEventFactory.REASON_RATE_UNAVAILABLE, event.getReason());
        assertEquals(1, event.getRetryCount());
        assertTrue(event.getValidationErrors().isEmpty());
    }

    @Test
    void createsFailedEventFields() {
        InvoiceEvent event = factory("failed-message").createFailedEvent(incoming(InvoiceStatus.RETRY, 3), 3);

        assertEquals("failed-message", event.getMessageId());
        assertEquals(FIXED_INSTANT.toString(), event.getEventTimestamp());
        assertEquals(InvoiceStatus.FAILED, event.getStatus());
        assertEquals(EnrichmentEventFactory.REASON_RATE_UNAVAILABLE, event.getReason());
        assertEquals(3, event.getRetryCount());
        assertTrue(event.getValidationErrors().isEmpty());
    }

    @Test
    void generatesFreshMessageIdEveryTime() {
        AtomicInteger sequence = new AtomicInteger();
        EnrichmentEventFactory factory = new EnrichmentEventFactory(
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                () -> "message-" + sequence.incrementAndGet());

        assertEquals("message-1", factory.createEnrichedEvent(incoming(InvoiceStatus.VALIDATED, 0)).getMessageId());
        assertEquals("message-2", factory.createEnrichedEvent(incoming(InvoiceStatus.VALIDATED, 0)).getMessageId());
    }

    @Test
    void blankGeneratedMessageIdIsRejected() {
        EnrichmentEventFactory factory = factory("   ");

        assertThrows(IllegalStateException.class,
                () -> factory.createEnrichedEvent(incoming(InvoiceStatus.VALIDATED, 0)));
    }

    @Test
    void invalidRetryCountsAreRejectedForRetryAndFailedEvents() {
        EnrichmentEventFactory factory = factory("message");
        InvoiceEvent incoming = incoming(InvoiceStatus.RETRY, 1);

        assertThrows(IllegalArgumentException.class, () -> factory.createRetryEvent(incoming, 0));
        assertThrows(IllegalArgumentException.class, () -> factory.createRetryEvent(incoming, -1));
        assertThrows(IllegalArgumentException.class, () -> factory.createFailedEvent(incoming, 0));
        assertThrows(IllegalArgumentException.class, () -> factory.createFailedEvent(incoming, -1));
    }

    private static EnrichmentEventFactory factory(String messageId) {
        return new EnrichmentEventFactory(Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC), () -> messageId);
    }

    private static InvoiceEvent incoming(InvoiceStatus status, int retryCount) {
        return new InvoiceEvent(
                "incoming-message",
                "2026-06-22T12:00:00Z",
                status,
                new Invoice(),
                List.of("old validation error"),
                "old reason",
                retryCount);
    }
}
