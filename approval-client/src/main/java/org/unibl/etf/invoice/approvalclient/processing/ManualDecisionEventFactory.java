package org.unibl.etf.invoice.approvalclient.processing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Invoice;

public class ManualDecisionEventFactory {
    public static final String REASON_MANUAL_APPROVAL_REQUIRED = "MANUAL_APPROVAL_REQUIRED";
    public static final String REASON_MANUAL_APPROVED = "MANUAL_APPROVED";
    public static final String REASON_MANUAL_REJECTED_PREFIX = "MANUAL_REJECTED:";

    private final Clock clock;
    private final Supplier<String> messageIdSupplier;

    public ManualDecisionEventFactory() {
        this(Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    public ManualDecisionEventFactory(Clock clock, Supplier<String> messageIdSupplier) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.messageIdSupplier = Objects.requireNonNull(messageIdSupplier, "messageIdSupplier must not be null");
    }

    public InvoiceEvent createApprovedEvent(InvoiceEvent pendingEvent) {
        validatePendingEvent(pendingEvent);
        return createEvent(pendingEvent, InvoiceStatus.APPROVED, REASON_MANUAL_APPROVED);
    }

    public InvoiceEvent createRejectedEvent(InvoiceEvent pendingEvent, String userReason, int maximumReasonLength) {
        validatePendingEvent(pendingEvent);
        String trimmedReason = validateUserReason(userReason, maximumReasonLength);
        return createEvent(pendingEvent, InvoiceStatus.REJECTED, REASON_MANUAL_REJECTED_PREFIX + " " + trimmedReason);
    }

    public static String validateUserReason(String userReason, int maximumReasonLength) {
        if (maximumReasonLength <= 0) {
            throw new IllegalArgumentException("maximumReasonLength must be greater than zero");
        }
        String trimmedReason = userReason == null ? "" : userReason.trim();
        if (trimmedReason.isBlank()) {
            throw new IllegalArgumentException("Manual rejection reason must not be blank");
        }
        if (trimmedReason.length() > maximumReasonLength) {
            throw new IllegalArgumentException("Manual rejection reason exceeds configured maximum length");
        }
        return trimmedReason;
    }

    private InvoiceEvent createEvent(InvoiceEvent pendingEvent, InvoiceStatus status, String reason) {
        String messageId = messageIdSupplier.get();
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalStateException("Generated manual decision messageId must not be blank");
        }
        return new InvoiceEvent(
                messageId,
                Instant.now(clock).toString(),
                status,
                pendingEvent.getInvoice(),
                List.of(),
                reason,
                pendingEvent.getRetryCount());
    }

    private static void validatePendingEvent(InvoiceEvent event) {
        Objects.requireNonNull(event, "pendingEvent must not be null");
        if (event.getStatus() != InvoiceStatus.PENDING_APPROVAL) {
            throw new IllegalArgumentException("Pending event status must be PENDING_APPROVAL");
        }
        Invoice invoice = event.getInvoice();
        if (invoice == null) {
            throw new IllegalArgumentException("Pending event invoice must not be null");
        }
        if (invoice.getId() == null || invoice.getId().isBlank()) {
            throw new IllegalArgumentException("Invoice ID must not be blank");
        }
        if (invoice.getTotalBam() == null) {
            throw new IllegalArgumentException("Invoice totalBam must not be null");
        }
        if (invoice.getTotalBam().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Invoice totalBam must be greater than zero");
        }
        if (invoice.getRateSource() == null) {
            throw new IllegalArgumentException("Invoice rateSource must not be null");
        }
        if (event.getRetryCount() < 0) {
            throw new IllegalArgumentException("Pending event retryCount must not be negative");
        }
    }
}
