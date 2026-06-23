package org.unibl.etf.invoice.restapi.api.model;

import java.math.BigDecimal;

import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;

public final class ClientSummaryResponse {
    private final String jib;
    private final BigDecimal totalBAM;
    private final long count;
    private final String lastInvoiceId;
    private final String lastUpdated;

    public ClientSummaryResponse(String jib, BigDecimal totalBAM, long count, String lastInvoiceId, String lastUpdated) {
        this.jib = jib;
        this.totalBAM = totalBAM;
        this.count = count;
        this.lastInvoiceId = lastInvoiceId;
        this.lastUpdated = lastUpdated;
    }

    public static ClientSummaryResponse from(ClientInvoiceSummary summary) {
        return new ClientSummaryResponse(
                summary.getClientJib(),
                summary.getTotalBam(),
                summary.getCount(),
                summary.getLastInvoiceId(),
                summary.getLastUpdated());
    }

    public String getJib() {
        return jib;
    }

    public BigDecimal getTotalBAM() {
        return totalBAM;
    }

    public long getCount() {
        return count;
    }

    public String getLastInvoiceId() {
        return lastInvoiceId;
    }

    public String getLastUpdated() {
        return lastUpdated;
    }
}
