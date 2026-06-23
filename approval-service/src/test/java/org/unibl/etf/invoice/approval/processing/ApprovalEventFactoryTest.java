package org.unibl.etf.invoice.approval.processing;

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

class ApprovalEventFactoryTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-22T12:15:30Z");

    @Test
    void createsApprovedEventFields() {
        ApprovalEventFactory factory = factory("approved-message");
        InvoiceEvent incoming = incoming(2);

        InvoiceEvent event = factory.createAutomaticallyApprovedEvent(incoming);

        assertEquals("approved-message", event.getMessageId());
        assertNotEquals(incoming.getMessageId(), event.getMessageId());
        assertEquals(FIXED_INSTANT.toString(), event.getEventTimestamp());
        assertEquals(InvoiceStatus.APPROVED, event.getStatus());
        assertEquals(incoming.getInvoice(), event.getInvoice());
        assertEquals(2, event.getRetryCount());
        assertTrue(event.getValidationErrors().isEmpty());
        assertEquals(ApprovalEventFactory.REASON_AUTO_APPROVED, event.getReason());
    }

    @Test
    void createsPendingApprovalEventFields() {
        InvoiceEvent event = factory("pending-message").createPendingApprovalEvent(incoming(3));

        assertEquals("pending-message", event.getMessageId());
        assertEquals(FIXED_INSTANT.toString(), event.getEventTimestamp());
        assertEquals(InvoiceStatus.PENDING_APPROVAL, event.getStatus());
        assertEquals(3, event.getRetryCount());
        assertTrue(event.getValidationErrors().isEmpty());
        assertEquals(ApprovalEventFactory.REASON_MANUAL_APPROVAL_REQUIRED, event.getReason());
    }

    @Test
    void generatesFreshMessageIdEveryTime() {
        AtomicInteger sequence = new AtomicInteger();
        ApprovalEventFactory factory = new ApprovalEventFactory(
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                () -> "message-" + sequence.incrementAndGet());

        assertEquals("message-1", factory.createAutomaticallyApprovedEvent(incoming(0)).getMessageId());
        assertEquals("message-2", factory.createPendingApprovalEvent(incoming(0)).getMessageId());
    }

    @Test
    void blankGeneratedMessageIdIsRejected() {
        ApprovalEventFactory factory = factory("   ");

        assertThrows(IllegalStateException.class, () -> factory.createAutomaticallyApprovedEvent(incoming(0)));
    }

    private static ApprovalEventFactory factory(String messageId) {
        return new ApprovalEventFactory(Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC), () -> messageId);
    }

    private static InvoiceEvent incoming(int retryCount) {
        return new InvoiceEvent(
                "incoming-message",
                "2026-06-22T12:00:00Z",
                InvoiceStatus.ENRICHED,
                new Invoice(),
                List.of("old validation error"),
                "old reason",
                retryCount);
    }
}
