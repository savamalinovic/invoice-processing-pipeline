package org.unibl.etf.invoice.parser.redis;

public class InvoiceDeduplicationException extends Exception {
    public InvoiceDeduplicationException(String message) {
        super(message);
    }

    public InvoiceDeduplicationException(String message, Throwable cause) {
        super(message, cause);
    }
}
