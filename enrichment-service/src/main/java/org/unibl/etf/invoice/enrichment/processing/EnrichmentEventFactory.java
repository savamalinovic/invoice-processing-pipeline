package org.unibl.etf.invoice.enrichment.processing;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Invoice;

public class EnrichmentEventFactory {
    public static final String REASON_RATE_UNAVAILABLE = "RATE_UNAVAILABLE";

    private final Clock clock;
    private final Supplier<String> messageIdSupplier;

    public EnrichmentEventFactory() {
        this(Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    public EnrichmentEventFactory(Clock clock, Supplier<String> messageIdSupplier) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null").withZone(ZoneOffset.UTC);
        this.messageIdSupplier = Objects.requireNonNull(messageIdSupplier, "messageIdSupplier must not be null");
    }

    public InvoiceEvent createEnrichedEvent(InvoiceEvent incomingEvent) {
        Objects.requireNonNull(incomingEvent, "incomingEvent must not be null");
        return event(InvoiceStatus.ENRICHED, incomingEvent.getInvoice(), null, incomingEvent.getRetryCount());
    }

    public InvoiceEvent createRetryEvent(InvoiceEvent incomingEvent, int retryCount) {
        Objects.requireNonNull(incomingEvent, "incomingEvent must not be null");
        return event(InvoiceStatus.RETRY, incomingEvent.getInvoice(), REASON_RATE_UNAVAILABLE,
                requirePositiveRetryCount(retryCount));
    }

    public InvoiceEvent createFailedEvent(InvoiceEvent incomingEvent, int retryCount) {
        Objects.requireNonNull(incomingEvent, "incomingEvent must not be null");
        return event(InvoiceStatus.FAILED, incomingEvent.getInvoice(), REASON_RATE_UNAVAILABLE,
                requirePositiveRetryCount(retryCount));
    }

    private InvoiceEvent event(InvoiceStatus status, Invoice invoice, String reason, int retryCount) {
        return new InvoiceEvent(
                newMessageId(),
                Instant.now(clock).toString(),
                status,
                Objects.requireNonNull(invoice, "invoice must not be null"),
                List.of(),
                reason,
                retryCount);
    }

    private String newMessageId() {
        String messageId = messageIdSupplier.get();
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalStateException("Generated messageId must not be blank");
        }
        return messageId;
    }

    private static int requirePositiveRetryCount(int retryCount) {
        if (retryCount <= 0) {
            throw new IllegalArgumentException("retryCount must be greater than zero");
        }
        return retryCount;
    }
}
