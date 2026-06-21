package org.unibl.etf.invoice.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class InvoiceModelTest {

    @Test
    void constructsClientInvoiceItemAndInvoiceWithFieldAccess() {
        Client client = new Client("Example Client", "4400000000001", "client@example.com");
        InvoiceItem item = new InvoiceItem("Consulting", new BigDecimal("2.50"), new BigDecimal("100.25"));
        Invoice invoice = new Invoice(
                "INV-001",
                client,
                LocalDate.of(2026, 6, 21),
                "EUR",
                List.of(item),
                new BigDecimal("250.625"),
                RateSource.API);

        assertEquals("Example Client", client.getName());
        assertEquals("4400000000001", client.getJib());
        assertEquals("client@example.com", client.getEmail());
        assertEquals("Consulting", item.getDescription());
        assertEquals(new BigDecimal("2.50"), item.getQuantity());
        assertEquals(new BigDecimal("100.25"), item.getUnitPrice());
        assertEquals("INV-001", invoice.getId());
        assertEquals(client, invoice.getClient());
        assertEquals(LocalDate.of(2026, 6, 21), invoice.getDate());
        assertEquals("EUR", invoice.getCurrency());
        assertEquals(List.of(item), invoice.getItems());
        assertEquals(new BigDecimal("250.625"), invoice.getTotalBam());
        assertEquals(RateSource.API, invoice.getRateSource());
    }

    @Test
    void bigDecimalValuesRemainExact() {
        InvoiceItem item = new InvoiceItem("Precise item", new BigDecimal("0.10"), new BigDecimal("0.20"));
        Invoice invoice = new Invoice();
        invoice.setTotalBam(new BigDecimal("0.30"));

        assertEquals("0.10", item.getQuantity().toPlainString());
        assertEquals("0.20", item.getUnitPrice().toPlainString());
        assertEquals("0.30", invoice.getTotalBam().toPlainString());
    }

    @Test
    void nullItemListBecomesEmptyList() {
        Invoice invoice = new Invoice("INV-002", null, null, null, null, null, null);

        assertTrue(invoice.getItems().isEmpty());

        invoice.setItems(null);

        assertTrue(invoice.getItems().isEmpty());
    }

    @Test
    void modifyingOriginalItemListDoesNotMutateStoredList() {
        InvoiceItem first = new InvoiceItem("First", BigDecimal.ONE, BigDecimal.TEN);
        InvoiceItem second = new InvoiceItem("Second", BigDecimal.ONE, BigDecimal.ONE);
        List<InvoiceItem> inputItems = new ArrayList<>();
        inputItems.add(first);

        Invoice invoice = new Invoice("INV-003", null, null, null, inputItems, null, null);
        inputItems.add(second);

        assertEquals(List.of(first), invoice.getItems());
    }

    @Test
    void returnedItemListCannotMutateInternalList() {
        InvoiceItem item = new InvoiceItem("Locked", BigDecimal.ONE, BigDecimal.TEN);
        Invoice invoice = new Invoice("INV-004", null, null, null, List.of(item), null, null);

        assertThrows(UnsupportedOperationException.class, () -> invoice.getItems().add(
                new InvoiceItem("Attempted mutation", BigDecimal.ONE, BigDecimal.ONE)));
        assertEquals(List.of(item), invoice.getItems());
    }

    @Test
    void validationResultStoresStateErrorsAndTimestamp() {
        ValidationResult result = new ValidationResult(
                false,
                List.of("Missing id", "Missing total"),
                "2026-06-21T18:40:00Z");

        assertFalse(result.isValid());
        assertEquals(List.of("Missing id", "Missing total"), result.getErrors());
        assertEquals("2026-06-21T18:40:00Z", result.getValidatorTimestamp());
    }

    @Test
    void nullErrorsBecomeEmptyList() {
        ValidationResult result = new ValidationResult(true, null, "2026-06-21T18:41:00Z");

        assertTrue(result.getErrors().isEmpty());

        result.setErrors(null);

        assertTrue(result.getErrors().isEmpty());
    }

    @Test
    void validationResultCopiesErrorsAndExposesUnmodifiableList() {
        List<String> errors = new ArrayList<>();
        errors.add("Initial error");
        ValidationResult result = new ValidationResult(false, errors, "2026-06-21T18:42:00Z");

        errors.add("Late caller mutation");

        assertEquals(List.of("Initial error"), result.getErrors());
        assertThrows(UnsupportedOperationException.class, () -> result.getErrors().add("External mutation"));
        assertEquals(List.of("Initial error"), result.getErrors());
    }

    @Test
    void invoiceSerializesWithNestedObjectsAndKeepsEqualityContract() throws Exception {
        Client client = new Client("Serializable Client", "4400000000002", "serial@example.com");
        InvoiceItem item = new InvoiceItem("Serializable item", new BigDecimal("3.00"), new BigDecimal("19.99"));
        Invoice invoice = new Invoice(
                "INV-005",
                client,
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(item),
                new BigDecimal("59.97"),
                RateSource.CACHE);

        Invoice restored = roundTrip(invoice);

        assertEquals(invoice, restored);
        assertEquals(invoice.hashCode(), restored.hashCode());
        assertEquals(client, restored.getClient());
        assertEquals(List.of(item), restored.getItems());
    }

    private static Invoice roundTrip(Invoice invoice) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(invoice);
        }

        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (Invoice) input.readObject();
        }
    }
}
