package org.unibl.etf.invoice.approval.processing;

import java.math.BigDecimal;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approval.messaging.ApprovalEventHandlingException;
import org.unibl.etf.invoice.approval.messaging.ApprovalEventPublisher;
import org.unibl.etf.invoice.approval.messaging.ApprovalEventPublishingException;
import org.unibl.etf.invoice.approval.messaging.EnrichedInvoiceHandler;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Invoice;

public class ApprovalDecisionHandler implements EnrichedInvoiceHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalDecisionHandler.class);

    private final ApprovalEventFactory eventFactory;
    private final ApprovalEventPublisher publisher;
    private final BigDecimal autoApprovalThreshold;

    public ApprovalDecisionHandler(
            ApprovalEventFactory eventFactory,
            ApprovalEventPublisher publisher,
            BigDecimal autoApprovalThreshold) {
        this.eventFactory = Objects.requireNonNull(eventFactory, "eventFactory must not be null");
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.autoApprovalThreshold = requirePositive(autoApprovalThreshold, "autoApprovalThreshold");
    }

    @Override
    public void handle(InvoiceEvent event) throws ApprovalEventHandlingException {
        try {
            Invoice invoice = validateIncomingEvent(event);
            String invoiceId = invoice.getId();
            int comparison = invoice.getTotalBam().compareTo(autoApprovalThreshold);
            LOGGER.debug("Approval threshold comparison invoiceId={} totalBam={} threshold={} comparison={}",
                    invoiceId,
                    invoice.getTotalBam(),
                    autoApprovalThreshold,
                    comparison);
            if (comparison <= 0) {
                InvoiceEvent approved = eventFactory.createAutomaticallyApprovedEvent(event);
                LOGGER.info("Approval decision made invoiceId={} status={} reason={}",
                        invoiceId,
                        approved.getStatus(),
                        approved.getReason());
                publisher.publish(RabbitMqTopology.ROUTING_APPROVED, approved);
                LOGGER.info("Invoice automatically approved invoiceId={} messageId={}",
                        invoiceId,
                        approved.getMessageId());
            } else {
                InvoiceEvent pending = eventFactory.createPendingApprovalEvent(event);
                LOGGER.info("Approval decision made invoiceId={} status={} reason={}",
                        invoiceId,
                        pending.getStatus(),
                        pending.getReason());
                publisher.publish(RabbitMqTopology.ROUTING_PENDING_APPROVAL, pending);
                LOGGER.info("Invoice routed for manual approval invoiceId={} messageId={}",
                        invoiceId,
                        pending.getMessageId());
            }
        } catch (ApprovalEventPublishingException e) {
            throw new ApprovalEventHandlingException("Approval publication failed", e, true);
        } catch (ApprovalEventHandlingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ApprovalEventHandlingException("Unexpected approval handler failure", e, true);
        }
    }

    private static Invoice validateIncomingEvent(InvoiceEvent event) throws ApprovalEventHandlingException {
        if (event == null) {
            throw permanent("Invoice event must not be null");
        }
        if (event.getStatus() != InvoiceStatus.ENRICHED) {
            throw permanent("Invoice event status must be ENRICHED");
        }
        Invoice invoice = event.getInvoice();
        if (invoice == null) {
            throw permanent("Invoice event invoice must not be null");
        }
        if (invoice.getId() == null || invoice.getId().isBlank()) {
            throw permanent("Invoice ID must not be blank");
        }
        if (invoice.getTotalBam() == null) {
            throw permanent("Enriched invoice totalBam must not be null");
        }
        if (invoice.getTotalBam().compareTo(BigDecimal.ZERO) <= 0) {
            throw permanent("Enriched invoice totalBam must be greater than zero");
        }
        if (invoice.getRateSource() == null) {
            throw permanent("Enriched invoice rateSource must not be null");
        }
        if (event.getRetryCount() < 0) {
            throw permanent("Invoice event retryCount must not be negative");
        }
        return invoice;
    }

    private static ApprovalEventHandlingException permanent(String message) {
        LOGGER.warn("Permanent approval event data problem reason={}", message);
        return new ApprovalEventHandlingException(message, false);
    }

    private static BigDecimal requirePositive(BigDecimal value, String name) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }
}
