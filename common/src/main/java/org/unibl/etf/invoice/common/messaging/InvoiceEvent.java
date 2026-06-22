package org.unibl.etf.invoice.common.messaging;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.unibl.etf.invoice.common.model.Invoice;

public class InvoiceEvent implements Serializable {
    private static final long serialVersionUID = 1L;

    private String messageId;
    private String eventTimestamp;
    private InvoiceStatus status;
    private Invoice invoice;
    private List<String> validationErrors = new ArrayList<>();
    private String reason;
    private int retryCount;

    public InvoiceEvent() {
    }

    public InvoiceEvent(
            String messageId,
            String eventTimestamp,
            InvoiceStatus status,
            Invoice invoice,
            List<String> validationErrors,
            String reason,
            int retryCount) {
        this.messageId = messageId;
        this.eventTimestamp = eventTimestamp;
        this.status = status;
        this.invoice = invoice;
        setValidationErrors(validationErrors);
        setReason(reason);
        setRetryCount(retryCount);
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getEventTimestamp() {
        return eventTimestamp;
    }

    public void setEventTimestamp(String eventTimestamp) {
        this.eventTimestamp = eventTimestamp;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public void setStatus(InvoiceStatus status) {
        this.status = status;
    }

    public Invoice getInvoice() {
        return invoice;
    }

    public void setInvoice(Invoice invoice) {
        this.invoice = invoice;
    }

    public List<String> getValidationErrors() {
        return Collections.unmodifiableList(validationErrors);
    }

    public void setValidationErrors(List<String> validationErrors) {
        this.validationErrors = validationErrors == null ? new ArrayList<>() : new ArrayList<>(validationErrors);
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason == null || reason.isBlank() ? null : reason;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        if (retryCount < 0) {
            throw new IllegalArgumentException("retryCount must not be negative");
        }
        this.retryCount = retryCount;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof InvoiceEvent that)) {
            return false;
        }
        return retryCount == that.retryCount
                && Objects.equals(messageId, that.messageId)
                && Objects.equals(eventTimestamp, that.eventTimestamp)
                && status == that.status
                && Objects.equals(invoice, that.invoice)
                && Objects.equals(validationErrors, that.validationErrors)
                && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(messageId, eventTimestamp, status, invoice, validationErrors, reason, retryCount);
    }

    @Override
    public String toString() {
        return "InvoiceEvent{"
                + "messageId='" + messageId + '\''
                + ", eventTimestamp='" + eventTimestamp + '\''
                + ", status=" + status
                + ", invoiceId='" + invoiceId() + '\''
                + ", validationErrorCount=" + validationErrors.size()
                + ", reasonPresent=" + (reason != null)
                + ", retryCount=" + retryCount
                + '}';
    }

    private String invoiceId() {
        return invoice == null ? null : invoice.getId();
    }
}
