package org.unibl.etf.invoice.common.tcp;

public class InvoiceFrameException extends Exception {
    public InvoiceFrameException(String message) {
        super(message);
    }

    public InvoiceFrameException(String message, Throwable cause) {
        super(message, cause);
    }
}
