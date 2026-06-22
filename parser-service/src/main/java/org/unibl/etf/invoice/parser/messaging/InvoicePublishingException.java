package org.unibl.etf.invoice.parser.messaging;

public class InvoicePublishingException extends Exception {
    public InvoicePublishingException(String message) {
        super(message);
    }

    public InvoicePublishingException(String message, Throwable cause) {
        super(message, cause);
    }
}
