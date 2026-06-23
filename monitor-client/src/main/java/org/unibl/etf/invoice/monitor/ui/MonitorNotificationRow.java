package org.unibl.etf.invoice.monitor.ui;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public final class MonitorNotificationRow {
    private final String invoiceId;
    private final String clientName;
    private final BigDecimal totalBam;
    private final InvoiceStatus status;
    private final String notificationTimestamp;
    private final String receivedAt;

    public MonitorNotificationRow(
            String invoiceId,
            String clientName,
            BigDecimal totalBam,
            InvoiceStatus status,
            String notificationTimestamp,
            String receivedAt) {
        this.invoiceId = requireNotBlank(invoiceId, "invoiceId");
        this.clientName = requireNotBlank(clientName, "clientName");
        this.totalBam = Objects.requireNonNull(totalBam, "totalBam must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.notificationTimestamp = requireNotBlank(notificationTimestamp, "notificationTimestamp");
        this.receivedAt = requireNotBlank(receivedAt, "receivedAt");
    }

    public static MonitorNotificationRow from(ApprovedInvoiceNotification notification, Instant receivedAt) {
        Objects.requireNonNull(notification, "notification must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
        return new MonitorNotificationRow(
                notification.getInvoiceId(),
                notification.getClientName(),
                notification.getTotalBam(),
                notification.getStatus(),
                notification.getTimestamp(),
                receivedAt.toString());
    }

    public String getInvoiceId() {
        return invoiceId;
    }

    public String getClientName() {
        return clientName;
    }

    public BigDecimal getTotalBam() {
        return totalBam;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public String getNotificationTimestamp() {
        return notificationTimestamp;
    }

    public String getReceivedAt() {
        return receivedAt;
    }

    public String duplicateKey() {
        return invoiceId + '\u001f'
                + clientName + '\u001f'
                + totalBam.toPlainString() + '\u001f'
                + status.name() + '\u001f'
                + notificationTimestamp;
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        String trimmed = value.trim();
        if (trimmed.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MonitorNotificationRow that)) {
            return false;
        }
        return Objects.equals(invoiceId, that.invoiceId)
                && Objects.equals(clientName, that.clientName)
                && Objects.equals(totalBam, that.totalBam)
                && status == that.status
                && Objects.equals(notificationTimestamp, that.notificationTimestamp)
                && Objects.equals(receivedAt, that.receivedAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(invoiceId, clientName, totalBam, status, notificationTimestamp, receivedAt);
    }

    @Override
    public String toString() {
        return "MonitorNotificationRow{"
                + "invoiceId='" + invoiceId + '\''
                + ", clientNamePresent=" + (clientName != null)
                + ", totalBam=" + totalBam
                + ", status=" + status
                + ", notificationTimestamp='" + notificationTimestamp + '\''
                + ", receivedAt='" + receivedAt + '\''
                + '}';
    }
}
