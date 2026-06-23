package org.unibl.etf.invoice.enrichment.messaging;

public class InvoiceEventPublishingException extends Exception {
    private static final long serialVersionUID = 1L;

    public InvoiceEventPublishingException(String message) {
        super(message);
    }

    public InvoiceEventPublishingException(String message, Throwable cause) {
        super(message, cause);
    }
}
