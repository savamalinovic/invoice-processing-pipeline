package org.unibl.etf.invoice.common.aggregation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class ClientInvoiceSummaryTest {
    @Test
    void validValuesPreserveExactBigDecimal() {
        ClientInvoiceSummary summary = new ClientInvoiceSummary(
                "  4400999910001  ",
                new BigDecimal("123.4500"),
                2,
                "INV-2",
                "2026-06-23T10:15:30Z");

        assertEquals("4400999910001", summary.getClientJib());
        assertEquals(new BigDecimal("123.4500"), summary.getTotalBam());
        assertEquals(4, summary.getTotalBam().scale());
        assertEquals(2, summary.getCount());
    }

    @Test
    void invalidValuesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ClientInvoiceSummary(" ", BigDecimal.ZERO, 0, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ClientInvoiceSummary("jib", null, 0, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ClientInvoiceSummary("jib", new BigDecimal("-0.01"), 0, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ClientInvoiceSummary("jib", BigDecimal.ZERO, -1, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ClientInvoiceSummary("jib", BigDecimal.ONE, 1, "INV-1", " "));
    }

    @Test
    void safeToStringAvoidsClientDetails() {
        ClientInvoiceSummary summary = new ClientInvoiceSummary(
                "jib-123",
                new BigDecimal("10.00"),
                1,
                "INV-1",
                "2026-06-23T10:15:30Z");

        String text = summary.toString();

        assertTrue(text.contains("jib-123"));
        assertTrue(text.contains("INV-1"));
        assertFalse(text.contains("email"));
        assertFalse(text.contains("InvoiceItem"));
    }
}
