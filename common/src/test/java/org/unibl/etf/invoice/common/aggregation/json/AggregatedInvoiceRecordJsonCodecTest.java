package org.unibl.etf.invoice.common.aggregation.json;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class AggregatedInvoiceRecordJsonCodecTest {
    private final AggregatedInvoiceRecordJsonCodec codec = new AggregatedInvoiceRecordJsonCodec();

    @Test
    void fullRecordRoundTripPreservesJsonShape() throws Exception {
        AggregatedInvoiceRecord record = record(InvoiceStatus.ENRICHED);

        AggregatedInvoiceRecord copy = codec.deserialize(codec.serialize(record));

        assertEquals(record, copy);
        String json = json(record);
        assertTrue(json.contains("\"invoiceId\""));
        assertTrue(json.contains("\"invoice\""));
        assertTrue(json.contains("\"status\""));
        assertTrue(json.contains("\"validationErrors\""));
        assertTrue(json.contains("\"reason\""));
        assertTrue(json.contains("\"retryCount\""));
        assertTrue(json.contains("\"lastMessageId\""));
        assertTrue(json.contains("\"lastEventTimestamp\""));
        assertTrue(json.contains("\"updatedAt\""));
        assertTrue(json.contains("\"version\""));
    }

    @Test
    void bigDecimalAndLocalDateRoundTripPreservesExactValues() throws Exception {
        AggregatedInvoiceRecord copy = codec.deserialize(codec.serialize(record(InvoiceStatus.APPROVED)));

        assertEquals(LocalDate.of(2026, 6, 22), copy.getInvoice().getDate());
        assertEquals(new BigDecimal("123.4500"), copy.getInvoice().getTotalBam());
        assertEquals(4, copy.getInvoice().getTotalBam().scale());
        assertEquals(new BigDecimal("2.500"), copy.getInvoice().getItems().get(0).getQuantity());
        assertEquals(3, copy.getInvoice().getItems().get(0).getQuantity().scale());
    }

    @Test
    void allInvoiceStatusValuesRoundTrip() throws Exception {
        for (InvoiceStatus status : InvoiceStatus.values()) {
            AggregatedInvoiceRecord record = record(status);
            record.setInvoiceId("INV-" + status.name());
            record.getInvoice().setId("INV-" + status.name());

            assertEquals(status, codec.deserialize(codec.serialize(record)).getStatus());
        }
    }

    @Test
    void utf8ValuesRoundTrip() throws Exception {
        AggregatedInvoiceRecord record = record(InvoiceStatus.REJECTED);
        Invoice invoice = record.getInvoice();
        invoice.getClient().setName("Željko Čolić");
        invoice.getItems().get(0).setDescription("Usluga čćžšđ");
        record.setInvoice(invoice);

        AggregatedInvoiceRecord copy = codec.deserialize(codec.serialize(record));

        assertEquals("Željko Čolić", copy.getInvoice().getClient().getName());
        assertEquals("Usluga čćžšđ", copy.getInvoice().getItems().get(0).getDescription());
    }

    @Test
    void validationErrorsAreDefensivelyCopied() {
        List<String> errors = new ArrayList<>(List.of("first"));
        AggregatedInvoiceRecord record = record(InvoiceStatus.REJECTED);
        record.setValidationErrors(errors);

        errors.add("second");

        assertIterableEquals(List.of("first"), record.getValidationErrors());
        assertThrows(UnsupportedOperationException.class, () -> record.getValidationErrors().add("third"));
    }

    @Test
    void unknownJsonFieldsAreIgnored() throws Exception {
        String withUnknownField = json(record(InvoiceStatus.VALIDATED))
                .replaceFirst("\\{", "{\"futureField\":\"ignored\",");

        AggregatedInvoiceRecord copy = codec.deserialize(withUnknownField.getBytes(StandardCharsets.UTF_8));

        assertEquals("INV-1", copy.getInvoiceId());
    }

    @Test
    void malformedEmptyTrailingAndNullInputsAreRejected() {
        assertThrows(AggregatedInvoiceRecordJsonException.class,
                () -> codec.deserialize("{malformed".getBytes(StandardCharsets.UTF_8)));
        assertThrows(AggregatedInvoiceRecordJsonException.class, () -> codec.deserialize(new byte[0]));
        assertThrows(AggregatedInvoiceRecordJsonException.class,
                () -> codec.deserialize((json(record(InvoiceStatus.VALIDATED)) + " {}")
                        .getBytes(StandardCharsets.UTF_8)));
        assertThrows(AggregatedInvoiceRecordJsonException.class, () -> codec.serialize(null));
    }

    @Test
    void reasonRetryCountAndVersionValidationAreApplied() {
        AggregatedInvoiceRecord record = new AggregatedInvoiceRecord();

        record.setReason("   ");

        assertNull(record.getReason());
        assertThrows(IllegalArgumentException.class, () -> record.setRetryCount(-1));
        assertThrows(IllegalArgumentException.class, () -> record.setVersion(0));
        assertDoesNotThrow(() -> record.setVersion(1));
    }

    @Test
    void invoiceIsDefensivelyCopiedInAndOut() {
        Invoice original = invoice();
        AggregatedInvoiceRecord record = new AggregatedInvoiceRecord(
                "INV-1",
                original,
                InvoiceStatus.ENRICHED,
                List.of("checked"),
                "processed",
                1,
                "msg-1",
                "2026-06-22T12:15:30Z",
                "2026-06-22T12:16:00Z",
                1);

        original.getClient().setEmail("changed@example.com");
        original.getItems().get(0).setDescription("Changed");
        Invoice exposed = record.getInvoice();
        exposed.getClient().setName("Mutated outside");
        exposed.getItems().get(0).setUnitPrice(new BigDecimal("999.00"));

        assertEquals("billing@example.com", record.getInvoice().getClient().getEmail());
        assertEquals("Consulting service", record.getInvoice().getItems().get(0).getDescription());
        assertEquals(new BigDecimal("49.3800"), record.getInvoice().getItems().get(0).getUnitPrice());
    }

    @Test
    void safeToStringDoesNotExposeFullInvoiceOrValidationErrors() {
        AggregatedInvoiceRecord record = record(InvoiceStatus.REJECTED);
        String text = record.toString();

        assertTrue(text.contains("INV-1"));
        assertTrue(text.contains("validationErrorCount=1"));
        assertFalse(text.contains("Acme International"));
        assertFalse(text.contains("billing@example.com"));
        assertFalse(text.contains("Consulting service"));
        assertFalse(text.contains("checked"));
        assertFalse(text.contains("Client{"));
        assertFalse(text.contains("InvoiceItem{"));
        assertFalse(text.contains("Invoice{"));
    }

    private String json(AggregatedInvoiceRecord record) throws AggregatedInvoiceRecordJsonException {
        return new String(codec.serialize(record), StandardCharsets.UTF_8);
    }

    private static AggregatedInvoiceRecord record(InvoiceStatus status) {
        return new AggregatedInvoiceRecord(
                "INV-1",
                invoice(),
                status,
                List.of("checked"),
                "processed",
                1,
                "msg-1",
                "2026-06-22T12:15:30Z",
                "2026-06-22T12:16:00Z",
                1);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Acme International", "jib-123", "billing@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                List.of(new InvoiceItem("Consulting service", new BigDecimal("2.500"), new BigDecimal("49.3800"))),
                new BigDecimal("123.4500"),
                RateSource.API);
    }
}
