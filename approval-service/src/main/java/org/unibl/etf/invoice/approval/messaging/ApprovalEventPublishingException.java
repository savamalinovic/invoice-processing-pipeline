package org.unibl.etf.invoice.approval.messaging;

public class ApprovalEventPublishingException extends Exception {
    private static final long serialVersionUID = 1L;

    public ApprovalEventPublishingException(String message) {
        super(message);
    }

    public ApprovalEventPublishingException(String message, Throwable cause) {
        super(message, cause);
    }
}
