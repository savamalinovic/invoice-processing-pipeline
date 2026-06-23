package org.unibl.etf.invoice.common.aggregation;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

public final class ClientInvoiceSummary implements Serializable {
    private static final long serialVersionUID = 1L;

    private String clientJib;
    private BigDecimal totalBam;
    private long count;
    private String lastInvoiceId;
    private String lastUpdated;

    public ClientInvoiceSummary() {
    }

    @JsonCreator
    public ClientInvoiceSummary(
            @JsonProperty("clientJib") String clientJib,
            @JsonProperty("totalBam") BigDecimal totalBam,
            @JsonProperty("count") long count,
            @JsonProperty("lastInvoiceId") String lastInvoiceId,
            @JsonProperty("lastUpdated") String lastUpdated) {
        setClientJib(clientJib);
        setTotalBam(totalBam);
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        this.count = count;
        this.lastInvoiceId = normalizeOptional(lastInvoiceId);
        this.lastUpdated = normalizeOptional(lastUpdated);
        validateCountFields();
    }

    public String getClientJib() {
        return clientJib;
    }

    public void setClientJib(String clientJib) {
        this.clientJib = requireNotBlank(clientJib, "clientJib");
    }

    public BigDecimal getTotalBam() {
        return totalBam;
    }

    public void setTotalBam(BigDecimal totalBam) {
        if (totalBam == null) {
            throw new IllegalArgumentException("totalBam must not be null");
        }
        if (totalBam.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("totalBam must not be negative");
        }
        this.totalBam = totalBam;
    }

    public long getCount() {
        return count;
    }

    public void setCount(long count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        this.count = count;
    }

    public String getLastInvoiceId() {
        return lastInvoiceId;
    }

    public void setLastInvoiceId(String lastInvoiceId) {
        this.lastInvoiceId = normalizeOptional(lastInvoiceId);
        validateCountFields();
    }

    public String getLastUpdated() {
        return lastUpdated;
    }

    public void setLastUpdated(String lastUpdated) {
        this.lastUpdated = normalizeOptional(lastUpdated);
        validateCountFields();
    }

    private void validateCountFields() {
        if (count > 0 && (lastInvoiceId == null || lastUpdated == null)) {
            throw new IllegalArgumentException("lastInvoiceId and lastUpdated must be nonblank when count is positive");
        }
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

    private static String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ClientInvoiceSummary that)) {
            return false;
        }
        return count == that.count
                && Objects.equals(clientJib, that.clientJib)
                && Objects.equals(totalBam, that.totalBam)
                && Objects.equals(lastInvoiceId, that.lastInvoiceId)
                && Objects.equals(lastUpdated, that.lastUpdated);
    }

    @Override
    public int hashCode() {
        return Objects.hash(clientJib, totalBam, count, lastInvoiceId, lastUpdated);
    }

    @Override
    public String toString() {
        return "ClientInvoiceSummary{"
                + "clientJib='" + clientJib + '\''
                + ", totalBam=" + totalBam
                + ", count=" + count
                + ", lastInvoiceId='" + lastInvoiceId + '\''
                + ", lastUpdated='" + lastUpdated + '\''
                + '}';
    }
}
