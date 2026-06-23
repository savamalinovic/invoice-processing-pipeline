package org.unibl.etf.invoice.approvalclient.backend;

import java.util.Objects;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;

public final class ManualDecisionResult {
    private final String requestId;
    private final String invoiceId;
    private final InvoiceStatus resultingStatus;
    private final String outgoingMessageId;
    private final String decidedTimestamp;

    public ManualDecisionResult(
            String requestId,
            String invoiceId,
            InvoiceStatus resultingStatus,
            String outgoingMessageId,
            String decidedTimestamp) {
        this.requestId = requireNotBlank(requestId, "requestId");
        this.invoiceId = requireNotBlank(invoiceId, "invoiceId");
        this.resultingStatus = requireResultStatus(resultingStatus);
        this.outgoingMessageId = requireNotBlank(outgoingMessageId, "outgoingMessageId");
        this.decidedTimestamp = requireNotBlank(decidedTimestamp, "decidedTimestamp");
    }

    public String getRequestId() {
        return requestId;
    }

    public String getInvoiceId() {
        return invoiceId;
    }

    public InvoiceStatus getResultingStatus() {
        return resultingStatus;
    }

    public String getOutgoingMessageId() {
        return outgoingMessageId;
    }

    public String getDecidedTimestamp() {
        return decidedTimestamp;
    }

    @Override
    public String toString() {
        return "ManualDecisionResult{"
                + "requestId='" + requestId + '\''
                + ", invoiceId='" + invoiceId + '\''
                + ", resultingStatus=" + resultingStatus
                + ", outgoingMessageId='" + outgoingMessageId + '\''
                + ", decidedTimestamp='" + decidedTimestamp + '\''
                + '}';
    }

    private static InvoiceStatus requireResultStatus(InvoiceStatus status) {
        if (status != InvoiceStatus.APPROVED && status != InvoiceStatus.REJECTED) {
            throw new IllegalArgumentException("resultingStatus must be APPROVED or REJECTED");
        }
        return Objects.requireNonNull(status, "resultingStatus must not be null");
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
