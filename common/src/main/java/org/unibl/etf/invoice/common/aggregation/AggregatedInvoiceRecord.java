package org.unibl.etf.invoice.common.aggregation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;

public class AggregatedInvoiceRecord implements Serializable {
    private static final long serialVersionUID = 1L;

    private String invoiceId;
    private Invoice invoice;
    private InvoiceStatus status;
    private List<String> validationErrors = new ArrayList<>();
    private String reason;
    private int retryCount;
    private String lastMessageId;
    private String lastEventTimestamp;
    private String updatedAt;
    private long version;

    public AggregatedInvoiceRecord() {
    }

    public AggregatedInvoiceRecord(
            String invoiceId,
            Invoice invoice,
            InvoiceStatus status,
            List<String> validationErrors,
            String reason,
            int retryCount,
            String lastMessageId,
            String lastEventTimestamp,
            String updatedAt,
            long version) {
        this.invoiceId = invoiceId;
        setInvoice(invoice);
        this.status = status;
        setValidationErrors(validationErrors);
        setReason(reason);
        setRetryCount(retryCount);
        this.lastMessageId = lastMessageId;
        this.lastEventTimestamp = lastEventTimestamp;
        this.updatedAt = updatedAt;
        setVersion(version);
    }

    public static AggregatedInvoiceRecord copyOf(AggregatedInvoiceRecord record) {
        if (record == null) {
            return null;
        }

        return new AggregatedInvoiceRecord(
                record.invoiceId,
                record.invoice,
                record.status,
                record.validationErrors,
                record.reason,
                record.retryCount,
                record.lastMessageId,
                record.lastEventTimestamp,
                record.updatedAt,
                record.version);
    }

    public String getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(String invoiceId) {
        this.invoiceId = invoiceId;
    }

    public Invoice getInvoice() {
        return copyInvoice(invoice);
    }

    public void setInvoice(Invoice invoice) {
        this.invoice = copyInvoice(invoice);
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public void setStatus(InvoiceStatus status) {
        this.status = status;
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

    public String getLastMessageId() {
        return lastMessageId;
    }

    public void setLastMessageId(String lastMessageId) {
        this.lastMessageId = lastMessageId;
    }

    public String getLastEventTimestamp() {
        return lastEventTimestamp;
    }

    public void setLastEventTimestamp(String lastEventTimestamp) {
        this.lastEventTimestamp = lastEventTimestamp;
    }

    public String getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        if (version <= 0) {
            throw new IllegalArgumentException("version must be greater than zero");
        }
        this.version = version;
    }

    public static Invoice copyInvoice(Invoice invoice) {
        if (invoice == null) {
            return null;
        }

        return new Invoice(
                invoice.getId(),
                copyClient(invoice.getClient()),
                invoice.getDate(),
                invoice.getCurrency(),
                copyItems(invoice.getItems()),
                invoice.getTotalBam(),
                invoice.getRateSource());
    }

    private static Client copyClient(Client client) {
        if (client == null) {
            return null;
        }
        return new Client(client.getName(), client.getJib(), client.getEmail());
    }

    private static List<InvoiceItem> copyItems(List<InvoiceItem> items) {
        List<InvoiceItem> copy = new ArrayList<>();
        if (items == null) {
            return copy;
        }
        for (InvoiceItem item : items) {
            if (item == null) {
                copy.add(null);
            } else {
                copy.add(new InvoiceItem(item.getDescription(), item.getQuantity(), item.getUnitPrice()));
            }
        }
        return copy;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AggregatedInvoiceRecord that)) {
            return false;
        }
        return retryCount == that.retryCount
                && version == that.version
                && Objects.equals(invoiceId, that.invoiceId)
                && Objects.equals(invoice, that.invoice)
                && status == that.status
                && Objects.equals(validationErrors, that.validationErrors)
                && Objects.equals(reason, that.reason)
                && Objects.equals(lastMessageId, that.lastMessageId)
                && Objects.equals(lastEventTimestamp, that.lastEventTimestamp)
                && Objects.equals(updatedAt, that.updatedAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                invoiceId,
                invoice,
                status,
                validationErrors,
                reason,
                retryCount,
                lastMessageId,
                lastEventTimestamp,
                updatedAt,
                version);
    }

    @Override
    public String toString() {
        return "AggregatedInvoiceRecord{"
                + "invoiceId='" + invoiceId + '\''
                + ", status=" + status
                + ", validationErrorCount=" + validationErrors.size()
                + ", reasonPresent=" + (reason != null)
                + ", retryCount=" + retryCount
                + ", lastMessageId='" + lastMessageId + '\''
                + ", lastEventTimestamp='" + lastEventTimestamp + '\''
                + ", updatedAt='" + updatedAt + '\''
                + ", version=" + version
                + '}';
    }
}
