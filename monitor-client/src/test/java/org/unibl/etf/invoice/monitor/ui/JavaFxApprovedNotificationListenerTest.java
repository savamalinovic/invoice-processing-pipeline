package org.unibl.etf.invoice.monitor.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

class JavaFxApprovedNotificationListenerTest {
    @Test
    void callbacksUseDispatcherAndDoNotEscapeSinkFailures() {
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        JavaFxApprovedNotificationListener listener = new JavaFxApprovedNotificationListener(dispatcher);
        ThrowingSink sink = new ThrowingSink();
        listener.attach(sink);

        listener.onNotification(notification(), Instant.parse("2026-06-23T10:20:30Z"));
        listener.onMalformedDatagram(5, new IllegalArgumentException("bad"));
        listener.onReceiverFailure(new IllegalStateException("failed"));
        listener.onReceiverStopped();

        assertEquals(4, dispatcher.dispatchCount);
        assertEquals(List.of("notification", "malformed", "failure", "stopped"), sink.callbacks);
    }

    @Test
    void callbackBeforeAttachmentIsToleratedAndNoRawDatagramIsRetained() {
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        JavaFxApprovedNotificationListener listener = new JavaFxApprovedNotificationListener(dispatcher);

        listener.onMalformedDatagram(12, new IllegalArgumentException("raw {json} should not be copied"));

        assertEquals(1, dispatcher.dispatchCount);
        assertTrue(dispatcher.actions.isEmpty());
    }

    private static ApprovedInvoiceNotification notification() {
        return new ApprovedInvoiceNotification(
                "INV-1",
                "Acme",
                new BigDecimal("123.45"),
                InvoiceStatus.APPROVED,
                "2026-06-23T10:15:30Z");
    }

    private static final class RecordingDispatcher implements UiDispatcher {
        private final List<Runnable> actions = new ArrayList<>();
        private int dispatchCount;

        @Override
        public void dispatch(Runnable action) {
            dispatchCount++;
            action.run();
        }
    }

    private static final class ThrowingSink implements JavaFxApprovedNotificationListener.Sink {
        private final List<String> callbacks = new ArrayList<>();

        @Override
        public void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt) {
            callbacks.add("notification");
            throw new IllegalStateException("sink");
        }

        @Override
        public void onMalformedDatagram(int byteLength, Throwable cause) {
            callbacks.add("malformed");
            throw new IllegalStateException("sink");
        }

        @Override
        public void onReceiverFailure(Throwable cause) {
            callbacks.add("failure");
            throw new IllegalStateException("sink");
        }

        @Override
        public void onReceiverStopped() {
            callbacks.add("stopped");
            throw new IllegalStateException("sink");
        }
    }
}
