package org.unibl.etf.invoice.approvalclient.model;

import java.util.Objects;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;

public final class PendingApprovalRequest {
    private final String requestId;
    private final String receivedTimestamp;
    private final InvoiceEvent event;

    public PendingApprovalRequest(
            String requestId,
            String receivedTimestamp,
            InvoiceEvent event,
            InvoiceEventJsonCodec jsonCodec) {
        this.requestId = requireNotBlank(requestId, "requestId");
        this.receivedTimestamp = requireNotBlank(receivedTimestamp, "receivedTimestamp");
        this.event = deepCopy(Objects.requireNonNull(event, "event must not be null"),
                Objects.requireNonNull(jsonCodec, "jsonCodec must not be null"));
    }

    public String getRequestId() {
        return requestId;
    }

    public String getReceivedTimestamp() {
        return receivedTimestamp;
    }

    public InvoiceEvent getEvent() {
        return event;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PendingApprovalRequest that)) {
            return false;
        }
        return Objects.equals(requestId, that.requestId)
                && Objects.equals(receivedTimestamp, that.receivedTimestamp)
                && Objects.equals(event, that.event);
    }

    @Override
    public int hashCode() {
        return Objects.hash(requestId, receivedTimestamp, event);
    }

    @Override
    public String toString() {
        return "PendingApprovalRequest{"
                + "requestId='" + requestId + '\''
                + ", receivedTimestamp='" + receivedTimestamp + '\''
                + ", messageId='" + event.getMessageId() + '\''
                + ", status=" + event.getStatus()
                + ", invoiceId='" + invoiceId(event) + '\''
                + ", retryCount=" + event.getRetryCount()
                + '}';
    }

    private static InvoiceEvent deepCopy(InvoiceEvent event, InvoiceEventJsonCodec jsonCodec) {
        try {
            return jsonCodec.deserialize(jsonCodec.serialize(event));
        } catch (InvoiceEventJsonException e) {
            throw new IllegalArgumentException("Could not detach pending approval event", e);
        }
    }

    private static String invoiceId(InvoiceEvent event) {
        return event.getInvoice() == null ? null : event.getInvoice().getId();
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
