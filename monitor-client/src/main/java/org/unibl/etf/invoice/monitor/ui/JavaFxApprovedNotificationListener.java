package org.unibl.etf.invoice.monitor.ui;

import java.time.Instant;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.monitor.multicast.ApprovedNotificationListener;

public final class JavaFxApprovedNotificationListener implements ApprovedNotificationListener {
    private static final Logger LOGGER = LoggerFactory.getLogger(JavaFxApprovedNotificationListener.class);

    private final UiDispatcher dispatcher;
    private volatile Sink sink;

    public JavaFxApprovedNotificationListener(UiDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
    }

    public void attach(Sink sink) {
        this.sink = Objects.requireNonNull(sink, "sink must not be null");
    }

    @Override
    public void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt) {
        String invoiceId = notification == null ? null : notification.getInvoiceId();
        dispatch("notification", invoiceId, () -> {
            Sink current = sink;
            if (current != null) {
                current.onNotification(notification, receivedAt);
            }
        });
    }

    @Override
    public void onMalformedDatagram(int byteLength, Throwable cause) {
        dispatch("malformed", null, () -> {
            Sink current = sink;
            if (current != null) {
                current.onMalformedDatagram(byteLength, cause);
            }
        });
    }

    @Override
    public void onReceiverFailure(Throwable cause) {
        dispatch("failure", null, () -> {
            Sink current = sink;
            if (current != null) {
                current.onReceiverFailure(cause);
            }
        });
    }

    @Override
    public void onReceiverStopped() {
        dispatch("stopped", null, () -> {
            Sink current = sink;
            if (current != null) {
                current.onReceiverStopped();
            }
        });
    }

    private void dispatch(String callback, String invoiceId, Runnable action) {
        try {
            dispatcher.dispatch(() -> {
                try {
                    action.run();
                    LOGGER.debug("Monitor listener update dispatched callback={} invoiceId={}",
                            callback,
                            invoiceId);
                } catch (RuntimeException e) {
                    LOGGER.warn("Monitor listener UI sink failure callback={} invoiceId={}",
                            callback,
                            invoiceId,
                            e);
                }
            });
        } catch (RuntimeException e) {
            LOGGER.warn("Monitor listener dispatch failure callback={} invoiceId={}", callback, invoiceId, e);
        }
    }

    public interface Sink {
        void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt);

        void onMalformedDatagram(int byteLength, Throwable cause);

        void onReceiverFailure(Throwable cause);

        void onReceiverStopped();
    }
}
