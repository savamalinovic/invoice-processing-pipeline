package org.unibl.etf.invoice.enrichment.messaging;

public class InvoiceEventHandlingException extends Exception {
    private static final long serialVersionUID = 1L;

    private final boolean requeue;

    public InvoiceEventHandlingException(String message, boolean requeue) {
        super(message);
        this.requeue = requeue;
    }

    public InvoiceEventHandlingException(String message, Throwable cause, boolean requeue) {
        super(message, cause);
        this.requeue = requeue;
    }

    public boolean shouldRequeue() {
        return requeue;
    }
}
