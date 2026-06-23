package org.unibl.etf.invoice.approval.processing;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;

public class ApprovalEventFactory {
    public static final String REASON_AUTO_APPROVED = "AUTO_APPROVED";
    public static final String REASON_MANUAL_APPROVAL_REQUIRED = "MANUAL_APPROVAL_REQUIRED";

    private final Clock clock;
    private final Supplier<String> messageIdSupplier;

    public ApprovalEventFactory() {
        this(Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    public ApprovalEventFactory(Clock clock, Supplier<String> messageIdSupplier) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.messageIdSupplier = Objects.requireNonNull(messageIdSupplier, "messageIdSupplier must not be null");
    }

    public InvoiceEvent createAutomaticallyApprovedEvent(InvoiceEvent enrichedEvent) {
        return createEvent(enrichedEvent, InvoiceStatus.APPROVED, REASON_AUTO_APPROVED);
    }

    public InvoiceEvent createPendingApprovalEvent(InvoiceEvent enrichedEvent) {
        return createEvent(enrichedEvent, InvoiceStatus.PENDING_APPROVAL, REASON_MANUAL_APPROVAL_REQUIRED);
    }

    private InvoiceEvent createEvent(InvoiceEvent enrichedEvent, InvoiceStatus status, String reason) {
        Objects.requireNonNull(enrichedEvent, "enrichedEvent must not be null");
        String messageId = messageIdSupplier.get();
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalStateException("Generated approval event messageId must not be blank");
        }

        return new InvoiceEvent(
                messageId,
                Instant.now(clock).toString(),
                status,
                enrichedEvent.getInvoice(),
                List.of(),
                reason,
                enrichedEvent.getRetryCount());
    }
}
