package org.unibl.etf.invoice.enrichment.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class InvoiceAmountCalculatorTest {
    private final InvoiceAmountCalculator calculator = new InvoiceAmountCalculator();

    @Test
    void calculatesSingleItemTotal() throws Exception {
        Invoice invoice = invoice(List.of(item("2", "3.50")));

        assertEquals(new BigDecimal("7.00"), calculator.calculateOriginalTotal(invoice));
    }

    @Test
    void calculatesMultipleItemTotalExactlyWithoutPrematureRounding() throws Exception {
        Invoice invoice = invoice(List.of(
                item("2.5", "3.333"),
                item("1.25", "4.444")));

        assertEquals(new BigDecimal("13.88750"), calculator.calculateOriginalTotal(invoice));
    }

    @Test
    void rejectsNullInvoice() {
        assertThrows(InvoiceEnrichmentException.class, () -> calculator.calculateOriginalTotal(null));
    }

    @Test
    void rejectsNullOrEmptyItems() {
        assertThrows(InvoiceEnrichmentException.class, () -> calculator.calculateOriginalTotal(invoice(null)));
        assertThrows(InvoiceEnrichmentException.class, () -> calculator.calculateOriginalTotal(invoice(List.of())));
    }

    @Test
    void rejectsNullItem() {
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(listWithNullItem())));
    }

    @Test
    void rejectsInvalidQuantity() {
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(List.of(item(null, "1")))));
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(List.of(item("0", "1")))));
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(List.of(item("-1", "1")))));
    }

    @Test
    void rejectsInvalidUnitPrice() {
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(List.of(item("1", null)))));
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(List.of(item("1", "0")))));
        assertThrows(InvoiceEnrichmentException.class,
                () -> calculator.calculateOriginalTotal(invoice(List.of(item("1", "-1")))));
    }

    @Test
    void doesNotMutateInvoiceOrItems() throws Exception {
        Invoice invoice = invoice(List.of(item("2", "3.50")));
        Invoice expected = invoice(List.of(item("2", "3.50")));

        calculator.calculateOriginalTotal(invoice);

        assertEquals(expected, invoice);
    }

    private static Invoice invoice(List<InvoiceItem> items) {
        return new Invoice(
                "INV-1",
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                items,
                null,
                null);
    }

    private static InvoiceItem item(String quantity, String unitPrice) {
        return new InvoiceItem(
                "Item",
                quantity == null ? null : new BigDecimal(quantity),
                unitPrice == null ? null : new BigDecimal(unitPrice));
    }

    private static List<InvoiceItem> listWithNullItem() {
        return java.util.Arrays.asList(item("1", "1"), null);
    }
}
