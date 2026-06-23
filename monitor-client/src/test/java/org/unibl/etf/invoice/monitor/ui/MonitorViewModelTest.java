package org.unibl.etf.invoice.monitor.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

class MonitorViewModelTest {
    private final UiDispatcher dispatcher = Runnable::run;

    @Test
    void initialEmptyState() {
        MonitorViewModel model = new MonitorViewModel(dispatcher, 3, 5);

        assertTrue(model.getRows().isEmpty());
        assertEquals("Stopped", model.connectionStatusProperty().get());
        assertEquals("Not listening.", model.operationStatusProperty().get());
        assertEquals(0, model.displayedCountProperty().get());
        assertEquals(0L, model.totalReceivedCountProperty().get());
    }

    @Test
    void validNotificationAddedNewestFirstAndBigDecimalPreserved() {
        MonitorViewModel model = new MonitorViewModel(dispatcher, 3, 5);

        model.onNotification(notification("INV-1", "123.4500", "2026-06-23T10:15:30Z"),
                Instant.parse("2026-06-23T10:20:30Z"));
        model.onNotification(notification("INV-2", "99.00", "2026-06-23T10:16:30Z"),
                Instant.parse("2026-06-23T10:21:30Z"));

        assertEquals("INV-2", model.getRows().getFirst().getInvoiceId());
        assertEquals(new BigDecimal("123.4500"), model.getRows().get(1).getTotalBam());
        assertEquals(4, model.getRows().get(1).getTotalBam().scale());
        assertEquals(2, model.displayedCountProperty().get());
        assertEquals(2L, model.totalReceivedCountProperty().get());
    }

    @Test
    void exactDuplicateSuppressedButSameInvoiceDifferentTimestampRetained() {
        MonitorViewModel model = new MonitorViewModel(dispatcher, 5, 5);

        model.onNotification(notification("INV-1", "123.45", "2026-06-23T10:15:30Z"), Instant.parse("2026-06-23T10:20:30Z"));
        model.onNotification(notification("INV-1", "123.45", "2026-06-23T10:15:30Z"), Instant.parse("2026-06-23T10:21:30Z"));
        model.onNotification(notification("INV-1", "123.45", "2026-06-23T10:16:30Z"), Instant.parse("2026-06-23T10:22:30Z"));

        assertEquals(2, model.getRows().size());
        assertEquals(3L, model.totalReceivedCountProperty().get());
        assertEquals(1L, model.duplicateCountProperty().get());
    }

    @Test
    void duplicateCacheAndRowsRemainBounded() {
        MonitorViewModel model = new MonitorViewModel(dispatcher, 2, 2);

        model.onNotification(notification("INV-1", "1.00", "2026-06-23T10:15:30Z"), Instant.parse("2026-06-23T10:20:30Z"));
        model.onNotification(notification("INV-2", "2.00", "2026-06-23T10:16:30Z"), Instant.parse("2026-06-23T10:21:30Z"));
        model.onNotification(notification("INV-3", "3.00", "2026-06-23T10:17:30Z"), Instant.parse("2026-06-23T10:22:30Z"));
        model.onNotification(notification("INV-1", "1.00", "2026-06-23T10:15:30Z"), Instant.parse("2026-06-23T10:23:30Z"));

        assertEquals(2, model.getRows().size());
        assertEquals("INV-1", model.getRows().getFirst().getInvoiceId());
        assertEquals("INV-3", model.getRows().get(1).getInvoiceId());
        assertEquals(0L, model.duplicateCountProperty().get());
        assertEquals(4L, model.totalReceivedCountProperty().get());
    }

    @Test
    void countersFailuresStoppedAndClearUpdateState() {
        MonitorViewModel model = new MonitorViewModel(dispatcher, 3, 5);

        model.markStarting("239.0.0.1:4446");
        model.markListening("239.0.0.1:4446");
        model.onNotification(notification("INV-1", "123.45", "2026-06-23T10:15:30Z"), Instant.parse("2026-06-23T10:20:30Z"));
        model.onMalformedDatagram(5, new IllegalArgumentException("bad"));
        model.onReceiverFailure(new IOExceptionForTest("network"));
        model.onReceiverStopped();
        model.clearRows();

        assertEquals(0, model.getRows().size());
        assertEquals(1L, model.malformedCountProperty().get());
        assertEquals("Stopped", model.connectionStatusProperty().get());
        assertEquals("Displayed notification history cleared.", model.operationStatusProperty().get());
    }

    private static ApprovedInvoiceNotification notification(String invoiceId, String totalBam, String timestamp) {
        return new ApprovedInvoiceNotification(
                invoiceId,
                "Acme",
                new BigDecimal(totalBam),
                InvoiceStatus.APPROVED,
                timestamp);
    }

    private static final class IOExceptionForTest extends RuntimeException {
        private static final long serialVersionUID = 1L;

        IOExceptionForTest(String message) {
            super(message);
        }
    }
}
