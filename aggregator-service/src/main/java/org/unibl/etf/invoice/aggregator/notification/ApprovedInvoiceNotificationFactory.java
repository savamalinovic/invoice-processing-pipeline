package org.unibl.etf.invoice.aggregator.notification;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public class ApprovedInvoiceNotificationFactory {
    private final Clock clock;

    public ApprovedInvoiceNotificationFactory(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ApprovedInvoiceNotification create(AggregatedInvoiceRecord record)
            throws InvoiceNotificationException {
        if (record == null) {
            throw new InvoiceNotificationException("record must not be null");
        }
        if (record.getStatus() != InvoiceStatus.APPROVED) {
            throw new InvoiceNotificationException("record status must be APPROVED");
        }
        Invoice invoice = record.getInvoice();
        if (invoice == null) {
            throw new InvoiceNotificationException("approved record invoice must not be null");
        }
        String invoiceId = requireNotBlank(invoice.getId(), "invoiceId");
        Client client = invoice.getClient();
        if (client == null) {
            throw new InvoiceNotificationException("approved record client must not be null");
        }
        String clientName = requireNotBlank(client.getName(), "clientName");
        BigDecimal totalBam = invoice.getTotalBam();
        if (totalBam == null || totalBam.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvoiceNotificationException("approved record totalBAM must be positive");
        }
        return new ApprovedInvoiceNotification(
                invoiceId,
                clientName,
                totalBam,
                InvoiceStatus.APPROVED,
                Instant.now(clock).toString());
    }

    private static String requireNotBlank(String value, String name) throws InvoiceNotificationException {
        if (value == null) {
            throw new InvoiceNotificationException(name + " must not be null");
        }
        String trimmed = value.trim();
        if (trimmed.isBlank()) {
            throw new InvoiceNotificationException(name + " must not be blank");
        }
        return trimmed;
    }
}
