package org.unibl.etf.invoice.common.notification;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonProperty;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;

public class ApprovedInvoiceNotification implements Serializable {
    private static final long serialVersionUID = 1L;

    private String invoiceId;
    private String clientName;
    private BigDecimal totalBam;
    private InvoiceStatus status;
    private String timestamp;

    public ApprovedInvoiceNotification() {
    }

    public ApprovedInvoiceNotification(
            String invoiceId,
            String clientName,
            BigDecimal totalBam,
            InvoiceStatus status,
            String timestamp) {
        setInvoiceId(invoiceId);
        setClientName(clientName);
        setTotalBam(totalBam);
        setStatus(status);
        setTimestamp(timestamp);
    }

    public String getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(String invoiceId) {
        this.invoiceId = requireNotBlank(invoiceId, "invoiceId");
    }

    public String getClientName() {
        return clientName;
    }

    public void setClientName(String clientName) {
        this.clientName = requireNotBlank(clientName, "clientName");
    }

    @JsonProperty("totalBAM")
    public BigDecimal getTotalBam() {
        return totalBam;
    }

    @JsonProperty("totalBAM")
    public void setTotalBam(BigDecimal totalBam) {
        if (totalBam == null) {
            throw new IllegalArgumentException("totalBam must not be null");
        }
        if (totalBam.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("totalBam must be positive");
        }
        this.totalBam = totalBam;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public void setStatus(InvoiceStatus status) {
        if (status != InvoiceStatus.APPROVED) {
            throw new IllegalArgumentException("status must be APPROVED");
        }
        this.status = status;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        String normalized = requireNotBlank(timestamp, "timestamp");
        try {
            Instant.parse(normalized);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("timestamp must be a valid ISO-8601 instant", e);
        }
        this.timestamp = normalized;
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        String trimmed = value.trim();
        if (trimmed.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ApprovedInvoiceNotification that)) {
            return false;
        }
        return Objects.equals(invoiceId, that.invoiceId)
                && Objects.equals(clientName, that.clientName)
                && Objects.equals(totalBam, that.totalBam)
                && status == that.status
                && Objects.equals(timestamp, that.timestamp);
    }

    @Override
    public int hashCode() {
        return Objects.hash(invoiceId, clientName, totalBam, status, timestamp);
    }

    @Override
    public String toString() {
        return "ApprovedInvoiceNotification{"
                + "invoiceId='" + invoiceId + '\''
                + ", clientNamePresent=" + (clientName != null)
                + ", totalBam=" + totalBam
                + ", status=" + status
                + ", timestamp='" + timestamp + '\''
                + '}';
    }
}
