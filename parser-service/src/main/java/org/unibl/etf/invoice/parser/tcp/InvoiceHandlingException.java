package org.unibl.etf.invoice.parser.tcp;

public class InvoiceHandlingException extends Exception {
    public InvoiceHandlingException(String message) {
        super(message);
    }

    public InvoiceHandlingException(String message, Throwable cause) {
        super(message, cause);
    }
}
