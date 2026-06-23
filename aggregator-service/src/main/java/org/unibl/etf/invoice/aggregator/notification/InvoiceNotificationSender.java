package org.unibl.etf.invoice.aggregator.notification;

import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public interface InvoiceNotificationSender extends AutoCloseable {
    void start() throws InvoiceNotificationException;

    void send(ApprovedInvoiceNotification notification) throws InvoiceNotificationException;

    @Override
    void close();
}
