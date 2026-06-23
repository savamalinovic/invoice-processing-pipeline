package org.unibl.etf.invoice.restapi.api.model;

import java.math.BigDecimal;

public final class InvoiceStatisticsResponse {
    private final long totalInvoices;
    private final BigDecimal totalBAM;
    private final BigDecimal averageBAM;
    private final long pendingCount;

    public InvoiceStatisticsResponse(
            long totalInvoices,
            BigDecimal totalBAM,
            BigDecimal averageBAM,
            long pendingCount) {
        this.totalInvoices = totalInvoices;
        this.totalBAM = totalBAM;
        this.averageBAM = averageBAM;
        this.pendingCount = pendingCount;
    }

    public long getTotalInvoices() {
        return totalInvoices;
    }

    public BigDecimal getTotalBAM() {
        return totalBAM;
    }

    public BigDecimal getAverageBAM() {
        return averageBAM;
    }

    public long getPendingCount() {
        return pendingCount;
    }
}
