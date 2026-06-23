package org.unibl.etf.invoice.monitor.multicast;

import java.time.Instant;

import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public interface ApprovedNotificationListener {
    void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt);

    void onMalformedDatagram(int byteLength, Throwable cause);

    void onReceiverFailure(Throwable cause);

    void onReceiverStopped();
}
