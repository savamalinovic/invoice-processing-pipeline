package org.unibl.etf.invoice.monitor.ui;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.LongProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyListProperty;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleListProperty;
import javafx.beans.property.SimpleLongProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public final class MonitorViewModel implements JavaFxApprovedNotificationListener.Sink {
    private static final Logger LOGGER = LoggerFactory.getLogger(MonitorViewModel.class);

    private final UiDispatcher dispatcher;
    private final int maxRows;
    private final ObservableList<MonitorNotificationRow> mutableRows = FXCollections.observableArrayList();
    private final SimpleListProperty<MonitorNotificationRow> rows =
            new SimpleListProperty<>(FXCollections.unmodifiableObservableList(mutableRows));
    private final StringProperty connectionStatus = new SimpleStringProperty("Stopped");
    private final StringProperty operationStatus = new SimpleStringProperty("Not listening.");
    private final BooleanProperty listening = new SimpleBooleanProperty(false);
    private final IntegerProperty displayedCount = new SimpleIntegerProperty();
    private final LongProperty totalReceivedCount = new SimpleLongProperty();
    private final LongProperty duplicateCount = new SimpleLongProperty();
    private final LongProperty malformedCount = new SimpleLongProperty();
    private final StringProperty endpointDescription = new SimpleStringProperty("-");
    private final BoundedDuplicateCache duplicateCache;

    public MonitorViewModel(UiDispatcher dispatcher, int maxRows, int duplicateCacheCapacity) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        if (maxRows <= 0 || maxRows > 100000) {
            throw new IllegalArgumentException("maxRows must be between 1 and 100000");
        }
        if (duplicateCacheCapacity <= 0) {
            throw new IllegalArgumentException("duplicateCacheCapacity must be greater than zero");
        }
        this.maxRows = maxRows;
        this.duplicateCache = new BoundedDuplicateCache(duplicateCacheCapacity);
        displayedCount.bind(Bindings.size(mutableRows));
    }

    public ObservableList<MonitorNotificationRow> getRows() {
        return rows.get();
    }

    public ReadOnlyListProperty<MonitorNotificationRow> rowsProperty() {
        return rows;
    }

    public ReadOnlyStringProperty connectionStatusProperty() {
        return connectionStatus;
    }

    public ReadOnlyStringProperty operationStatusProperty() {
        return operationStatus;
    }

    public ReadOnlyBooleanProperty listeningProperty() {
        return listening;
    }

    public ReadOnlyIntegerProperty displayedCountProperty() {
        return displayedCount;
    }

    public ReadOnlyLongProperty totalReceivedCountProperty() {
        return totalReceivedCount;
    }

    public ReadOnlyLongProperty duplicateCountProperty() {
        return duplicateCount;
    }

    public ReadOnlyLongProperty malformedCountProperty() {
        return malformedCount;
    }

    public ReadOnlyStringProperty endpointDescriptionProperty() {
        return endpointDescription;
    }

    public void markStarting(String endpoint) {
        dispatcher.dispatch(() -> {
            endpointDescription.set(safeText(endpoint));
            connectionStatus.set("Starting multicast receiver...");
            operationStatus.set("Starting multicast receiver...");
            listening.set(false);
        });
    }

    public void markListening(String endpoint) {
        dispatcher.dispatch(() -> {
            endpointDescription.set(safeText(endpoint));
            connectionStatus.set("Listening on " + safeText(endpoint));
            operationStatus.set("Listening for approved invoice notifications.");
            listening.set(true);
        });
    }

    public void markStartupFailed(String safeMessage) {
        dispatcher.dispatch(() -> {
            connectionStatus.set("Startup failed");
            operationStatus.set(safeText(safeMessage));
            listening.set(false);
        });
    }

    public void markShuttingDown() {
        dispatcher.dispatch(() -> {
            connectionStatus.set("Shutting down");
            operationStatus.set("Shutting down monitor client.");
            listening.set(false);
        });
    }

    public void markStopped() {
        dispatcher.dispatch(() -> markStoppedNow("Stopped"));
    }

    public void clearRows() {
        dispatcher.dispatch(() -> {
            mutableRows.clear();
            operationStatus.set("Displayed notification history cleared.");
        });
    }

    @Override
    public void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt) {
        if (notification == null || receivedAt == null) {
            return;
        }
        MonitorNotificationRow row = MonitorNotificationRow.from(notification, receivedAt);
        totalReceivedCount.set(totalReceivedCount.get() + 1L);
        if (!duplicateCache.add(row.duplicateKey())) {
            duplicateCount.set(duplicateCount.get() + 1L);
            operationStatus.set("Duplicate notification suppressed for invoice " + row.getInvoiceId() + ".");
            LOGGER.warn("Duplicate approved notification suppressed invoiceId={} timestamp={}",
                    row.getInvoiceId(),
                    row.getNotificationTimestamp());
            return;
        }
        mutableRows.add(0, row);
        operationStatus.set("Approved invoice notification received for invoice " + row.getInvoiceId() + ".");
        while (mutableRows.size() > maxRows) {
            MonitorNotificationRow removed = mutableRows.remove(mutableRows.size() - 1);
            LOGGER.debug("Monitor table trimmed invoiceId={}", removed.getInvoiceId());
        }
    }

    @Override
    public void onMalformedDatagram(int byteLength, Throwable cause) {
        malformedCount.set(malformedCount.get() + 1L);
        operationStatus.set("Malformed datagram ignored (" + byteLength + " bytes).");
    }

    @Override
    public void onReceiverFailure(Throwable cause) {
        connectionStatus.set("Receiver failed");
        operationStatus.set("Receiver failed: " + safeFailureText(cause));
        listening.set(false);
    }

    @Override
    public void onReceiverStopped() {
        markStoppedNow("Stopped");
    }

    private void markStoppedNow(String status) {
        connectionStatus.set(status);
        operationStatus.set("Stopped");
        listening.set(false);
    }

    private static String safeFailureText(Throwable cause) {
        if (cause == null) {
            return "No details available.";
        }
        String message = cause.getMessage();
        if (message == null || message.isBlank()) {
            message = cause.getClass().getSimpleName();
        }
        return safeText(message);
    }

    private static String safeText(String value) {
        if (value == null || value.isBlank()) {
            return "No details available.";
        }
        return value.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }

    static final class BoundedDuplicateCache {
        private final int capacity;
        private final Map<String, Boolean> entries;

        BoundedDuplicateCache(int capacity) {
            if (capacity <= 0) {
                throw new IllegalArgumentException("capacity must be greater than zero");
            }
            this.capacity = capacity;
            this.entries = new LinkedHashMap<>(16, 0.75f, false) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > BoundedDuplicateCache.this.capacity;
                }
            };
        }

        boolean add(String key) {
            Objects.requireNonNull(key, "key must not be null");
            if (entries.containsKey(key)) {
                return false;
            }
            entries.put(key, Boolean.TRUE);
            return true;
        }

        int size() {
            return entries.size();
        }
    }
}
