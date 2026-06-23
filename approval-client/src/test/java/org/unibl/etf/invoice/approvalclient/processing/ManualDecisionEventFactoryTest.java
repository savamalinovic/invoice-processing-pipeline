package org.unibl.etf.invoice.approvalclient.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class ManualDecisionEventFactoryTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-23T10:15:30Z");

    @Test
    void createsManualApprovedEvent() {
        ManualDecisionEventFactory factory = factory("approved-message");
        InvoiceEvent incoming = pendingEvent(2);

        InvoiceEvent event = factory.createApprovedEvent(incoming);

        assertEquals("approved-message", event.getMessageId());
        assertNotEquals(incoming.getMessageId(), event.getMessageId());
        assertEquals(FIXED_INSTANT.toString(), event.getEventTimestamp());
        assertEquals(InvoiceStatus.APPROVED, event.getStatus());
        assertEquals(ManualDecisionEventFactory.REASON_MANUAL_APPROVED, event.getReason());
        assertSame(incoming.getInvoice(), event.getInvoice());
        assertEquals(2, event.getRetryCount());
        assertTrue(event.getValidationErrors().isEmpty());
    }

    @Test
    void createsManualRejectedEventWithTrimmedUnicodeReason() {
        InvoiceEvent event = factory("rejected-message").createRejectedEvent(
                pendingEvent(3),
                "  Razlog: čćžšđ  ",
                100);

        assertEquals("rejected-message", event.getMessageId());
        assertEquals(InvoiceStatus.REJECTED, event.getStatus());
        assertEquals("MANUAL_REJECTED: Razlog: čćžšđ", event.getReason());
        assertEquals(3, event.getRetryCount());
    }

    @Test
    void generatesFreshMessageIdEveryTime() {
        AtomicInteger sequence = new AtomicInteger();
        ManualDecisionEventFactory factory = new ManualDecisionEventFactory(
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                () -> "message-" + sequence.incrementAndGet());

        assertEquals("message-1", factory.createApprovedEvent(pendingEvent(0)).getMessageId());
        assertEquals("message-2", factory.createRejectedEvent(pendingEvent(0), "reason", 20).getMessageId());
    }

    @Test
    void rejectsInvalidReasonsAndInputStatus() {
        ManualDecisionEventFactory factory = factory("message");

        assertThrows(IllegalArgumentException.class, () -> factory.createRejectedEvent(pendingEvent(0), " ", 20));
        assertThrows(IllegalArgumentException.class, () -> factory.createRejectedEvent(pendingEvent(0), "abcdef", 5));

        InvoiceEvent wrongStatus = pendingEvent(0);
        wrongStatus.setStatus(InvoiceStatus.ENRICHED);
        assertThrows(IllegalArgumentException.class, () -> factory.createApprovedEvent(wrongStatus));
    }

    @Test
    void blankGeneratedMessageIdIsRejected() {
        assertThrows(IllegalStateException.class, () -> factory(" ").createApprovedEvent(pendingEvent(0)));
    }

    private static ManualDecisionEventFactory factory(String messageId) {
        return new ManualDecisionEventFactory(Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC), () -> messageId);
    }

    private static InvoiceEvent pendingEvent(int retryCount) {
        return new InvoiceEvent(
                "pending-message",
                "2026-06-23T10:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice(),
                List.of("old validation error"),
                ManualDecisionEventFactory.REASON_MANUAL_APPROVAL_REQUIRED,
                retryCount);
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
}
