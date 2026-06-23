package org.unibl.etf.invoice.approvalclient.messaging;

public class PendingDeliverySettlementException extends Exception {
    public PendingDeliverySettlementException(String message) {
        super(message);
    }

    public PendingDeliverySettlementException(String message, Throwable cause) {
        super(message, cause);
    }
}
