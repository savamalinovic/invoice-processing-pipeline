package org.unibl.etf.invoice.aggregator.notification;

public class InvoiceNotificationException extends Exception {
    public InvoiceNotificationException(String message) {
        super(message);
    }

    public InvoiceNotificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
