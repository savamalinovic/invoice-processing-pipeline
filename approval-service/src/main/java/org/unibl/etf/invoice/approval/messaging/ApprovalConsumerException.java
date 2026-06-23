package org.unibl.etf.invoice.approval.messaging;

public class ApprovalConsumerException extends Exception {
    private static final long serialVersionUID = 1L;

    public ApprovalConsumerException(String message) {
        super(message);
    }

    public ApprovalConsumerException(String message, Throwable cause) {
        super(message, cause);
    }
}
