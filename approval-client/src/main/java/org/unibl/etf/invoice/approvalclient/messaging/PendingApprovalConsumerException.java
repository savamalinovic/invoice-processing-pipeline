package org.unibl.etf.invoice.approvalclient.messaging;

public class PendingApprovalConsumerException extends Exception {
    public PendingApprovalConsumerException(String message) {
        super(message);
    }

    public PendingApprovalConsumerException(String message, Throwable cause) {
        super(message, cause);
    }
}
