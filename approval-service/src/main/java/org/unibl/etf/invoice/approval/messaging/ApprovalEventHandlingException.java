package org.unibl.etf.invoice.approval.messaging;

public class ApprovalEventHandlingException extends Exception {
    private static final long serialVersionUID = 1L;

    private final boolean requeue;

    public ApprovalEventHandlingException(String message) {
        this(message, false);
    }

    public ApprovalEventHandlingException(String message, boolean requeue) {
        super(message);
        this.requeue = requeue;
    }

    public ApprovalEventHandlingException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public ApprovalEventHandlingException(String message, Throwable cause, boolean requeue) {
        super(message, cause);
        this.requeue = requeue;
    }

    public boolean shouldRequeue() {
        return requeue;
    }
}
