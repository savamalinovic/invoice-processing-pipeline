package org.unibl.etf.invoice.aggregator.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class ApprovedInvoiceNotificationFactoryTest {
    private final ApprovedInvoiceNotificationFactory factory = new ApprovedInvoiceNotificationFactory(
            Clock.fixed(Instant.parse("2026-06-23T10:15:30Z"), ZoneOffset.UTC));

    @Test
    void createsNotificationFromApprovedRecordWithoutMutation() throws Exception {
        AggregatedInvoiceRecord record = record(InvoiceStatus.APPROVED);
        Invoice before = record.getInvoice();

        var notification = factory.create(record);

        assertEquals("INV-1", notification.getInvoiceId());
        assertEquals("Acme International", notification.getClientName());
        assertEquals(new BigDecimal("123.4500"), notification.getTotalBam());
        assertEquals(InvoiceStatus.APPROVED, notification.getStatus());
        assertEquals("2026-06-23T10:15:30Z", notification.getTimestamp());
        assertEquals(before, record.getInvoice());
    }

    @Test
    void rejectsInvalidApprovedRecordData() {
        assertThrows(InvoiceNotificationException.class, () -> factory.create(null));
        assertThrows(InvoiceNotificationException.class, () -> factory.create(record(InvoiceStatus.ENRICHED)));

        AggregatedInvoiceRecord missingInvoice = record(InvoiceStatus.APPROVED);
        missingInvoice.setInvoice(null);
        assertThrows(InvoiceNotificationException.class, () -> factory.create(missingInvoice));

        AggregatedInvoiceRecord blankInvoiceId = record(InvoiceStatus.APPROVED);
        Invoice invoice = blankInvoiceId.getInvoice();
        invoice.setId(" ");
        blankInvoiceId.setInvoice(invoice);
        assertThrows(InvoiceNotificationException.class, () -> factory.create(blankInvoiceId));

        AggregatedInvoiceRecord missingClient = record(InvoiceStatus.APPROVED);
        invoice = missingClient.getInvoice();
        invoice.setClient(null);
        missingClient.setInvoice(invoice);
        assertThrows(InvoiceNotificationException.class, () -> factory.create(missingClient));

        AggregatedInvoiceRecord nonPositiveTotal = record(InvoiceStatus.APPROVED);
        invoice = nonPositiveTotal.getInvoice();
        invoice.setTotalBam(BigDecimal.ZERO);
        nonPositiveTotal.setInvoice(invoice);
        assertThrows(InvoiceNotificationException.class, () -> factory.create(nonPositiveTotal));
    }

    private static AggregatedInvoiceRecord record(InvoiceStatus status) {
        return new AggregatedInvoiceRecord(
                "INV-1",
                invoice(),
                status,
                List.of(),
                "processed",
                0,
                "msg-1",
                "2026-06-23T10:00:00Z",
                "2026-06-23T10:01:00Z",
                1L);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Acme International", "jib-123", "billing@example.com"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(new InvoiceItem("Service", BigDecimal.ONE, new BigDecimal("123.4500"))),
                new BigDecimal("123.4500"),
                RateSource.API);
    }
}
