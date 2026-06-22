package org.unibl.etf.invoice.common.messaging;

public enum InvoiceStatus {
    VALIDATED,
    REJECTED,
    ENRICHED,
    RETRY,
    FAILED,
    PENDING_APPROVAL,
    APPROVED
}
