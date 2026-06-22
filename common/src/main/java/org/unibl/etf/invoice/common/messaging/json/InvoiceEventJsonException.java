package org.unibl.etf.invoice.common.messaging.json;

public class InvoiceEventJsonException extends Exception {
    public InvoiceEventJsonException(String message) {
        super(message);
    }

    public InvoiceEventJsonException(String message, Throwable cause) {
        super(message, cause);
    }
}
