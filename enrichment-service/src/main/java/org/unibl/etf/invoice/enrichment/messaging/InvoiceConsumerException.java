package org.unibl.etf.invoice.enrichment.messaging;

public class InvoiceConsumerException extends Exception {
    private static final long serialVersionUID = 1L;

    public InvoiceConsumerException(String message) {
        super(message);
    }

    public InvoiceConsumerException(String message, Throwable cause) {
        super(message, cause);
    }
}
