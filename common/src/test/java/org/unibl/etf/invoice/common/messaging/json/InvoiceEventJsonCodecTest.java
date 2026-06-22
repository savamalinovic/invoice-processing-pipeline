package org.unibl.etf.invoice.common.messaging.json;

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
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class InvoiceEventJsonCodecTest {
    private final InvoiceEventJsonCodec codec = new InvoiceEventJsonCodec();

    @Test
    void validatedEventRoundTripPreservesJsonShape() throws Exception {
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);

        InvoiceEvent copy = codec.deserialize(codec.serialize(event));

        assertEquals(event, copy);
        String json = json(event);
        assertTrue(json.contains("\"messageId\""));
        assertTrue(json.contains("\"eventTimestamp\""));
        assertTrue(json.contains("\"status\""));
        assertTrue(json.contains("\"invoice\""));
        assertTrue(json.contains("\"validationErrors\""));
        assertTrue(json.contains("\"reason\""));
        assertTrue(json.contains("\"retryCount\""));
    }

    @Test
    void rejectedEventWithMultipleValidationErrorsRoundTrips() throws Exception {
        InvoiceEvent event = new InvoiceEvent(
                "msg-rejected",
                "2026-06-22T12:15:30Z",
                InvoiceStatus.REJECTED,
                invoice(),
                List.of("missing JIB", "invalid total"),
                "Validation failed",
                0);

        InvoiceEvent copy = codec.deserialize(codec.serialize(event));

        assertEquals(InvoiceStatus.REJECTED, copy.getStatus());
        assertIterableEquals(List.of("missing JIB", "invalid total"), copy.getValidationErrors());
        assertEquals("Validation failed", copy.getReason());
    }

    @Test
    void allInvoiceStatusValuesRoundTrip() throws Exception {
        for (InvoiceStatus status : InvoiceStatus.values()) {
            InvoiceEvent event = event(status);
            event.setMessageId("msg-" + status.name());

            assertEquals(status, codec.deserialize(codec.serialize(event)).getStatus());
        }
    }

    @Test
    void localDateRoundTripPreservesDateExactly() throws Exception {
        InvoiceEvent copy = codec.deserialize(codec.serialize(event(InvoiceStatus.VALIDATED)));

        assertEquals(LocalDate.of(2026, 6, 22), copy.getInvoice().getDate());
    }

    @Test
    void bigDecimalScaleAndValueArePreservedExactly() throws Exception {
        InvoiceEvent copy = codec.deserialize(codec.serialize(event(InvoiceStatus.VALIDATED)));

        assertEquals(new BigDecimal("123.4500"), copy.getInvoice().getTotalBam());
        assertEquals(4, copy.getInvoice().getTotalBam().scale());
        assertEquals(new BigDecimal("2.500"), copy.getInvoice().getItems().get(0).getQuantity());
        assertEquals(3, copy.getInvoice().getItems().get(0).getQuantity().scale());
        assertEquals(new BigDecimal("49.3800"), copy.getInvoice().getItems().get(0).getUnitPrice());
        assertEquals(4, copy.getInvoice().getItems().get(0).getUnitPrice().scale());
    }

    @Test
    void nullValidationErrorsBecomeEmptyList() {
        InvoiceEvent event = new InvoiceEvent("msg", "2026-06-22T12:15:30Z", InvoiceStatus.VALIDATED,
                invoice(), null, null, 0);

        assertTrue(event.getValidationErrors().isEmpty());
    }

    @Test
    void returnedValidationErrorListCannotMutateInternalState() {
        InvoiceEvent event = event(InvoiceStatus.REJECTED);

        assertThrows(UnsupportedOperationException.class, () -> event.getValidationErrors().add("new error"));
        assertEquals(1, event.getValidationErrors().size());
    }

    @Test
    void optionalNullAndBlankReasonsBecomeNull() throws Exception {
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);
        event.setReason("   ");

        InvoiceEvent copy = codec.deserialize(codec.serialize(event));

        assertNull(event.getReason());
        assertNull(copy.getReason());
    }

    @Test
    void negativeRetryCountIsRejectedAndRetryCountRoundTrips() throws Exception {
        InvoiceEvent event = event(InvoiceStatus.RETRY);
        event.setRetryCount(3);

        InvoiceEvent copy = codec.deserialize(codec.serialize(event));

        assertEquals(3, copy.getRetryCount());
        assertThrows(IllegalArgumentException.class, () -> event.setRetryCount(-1));
    }

    @Test
    void utf8ClientAndItemTextRoundTrip() throws Exception {
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);
        event.getInvoice().getClient().setName("Željko Čolić");
        event.getInvoice().getItems().get(0).setDescription("Usluga čćžšđ");

        InvoiceEvent copy = codec.deserialize(codec.serialize(event));

        assertEquals("Željko Čolić", copy.getInvoice().getClient().getName());
        assertEquals("Usluga čćžšđ", copy.getInvoice().getItems().get(0).getDescription());
    }

    @Test
    void unknownJsonFieldsAreIgnored() throws Exception {
        String withUnknownField = json(event(InvoiceStatus.VALIDATED)).replaceFirst("\\{", "{\"futureField\":\"ignored\",");

        InvoiceEvent copy = codec.deserialize(withUnknownField.getBytes(StandardCharsets.UTF_8));

        assertEquals("msg-1", copy.getMessageId());
    }

    @Test
    void malformedEmptyTrailingAndNullInputsAreRejected() {
        assertThrows(InvoiceEventJsonException.class,
                () -> codec.deserialize("{malformed".getBytes(StandardCharsets.UTF_8)));
        assertThrows(InvoiceEventJsonException.class, () -> codec.deserialize(new byte[0]));
        assertThrows(InvoiceEventJsonException.class,
                () -> codec.deserialize((json(event(InvoiceStatus.VALIDATED)) + " {}").getBytes(StandardCharsets.UTF_8)));
        assertThrows(InvoiceEventJsonException.class, () -> codec.serialize(null));
    }

    @Test
    void jsonContainsNoJavaSerializationMetadata() throws Exception {
        String json = json(event(InvoiceStatus.VALIDATED));

        assertFalse(json.contains("@class"));
        assertFalse(json.contains("serialVersionUID"));
    }

    @Test
    void eventToStringDoesNotContainFullInvoiceContents() {
        InvoiceEvent event = event(InvoiceStatus.REJECTED);
        String text = event.toString();

        assertTrue(text.contains("msg-1"));
        assertTrue(text.contains("INV-1"));
        assertTrue(text.contains("validationErrorCount=1"));
        assertFalse(text.contains("Acme International"));
        assertFalse(text.contains("jib-123"));
        assertFalse(text.contains("billing@example.com"));
        assertFalse(text.contains("Consulting service"));
        assertFalse(text.contains("Client{"));
        assertFalse(text.contains("InvoiceItem{"));
        assertFalse(text.contains("Invoice{"));
    }

    @Test
    void noArgumentConstructorSupportsPojoUsage() {
        InvoiceEvent event = new InvoiceEvent();

        assertDoesNotThrow(() -> event.setRetryCount(0));
        assertTrue(event.getValidationErrors().isEmpty());
    }

    private String json(InvoiceEvent event) throws InvoiceEventJsonException {
        return new String(codec.serialize(event), StandardCharsets.UTF_8);
    }

    private static InvoiceEvent event(InvoiceStatus status) {
        return new InvoiceEvent(
                "msg-1",
                "2026-06-22T12:15:30Z",
                status,
                invoice(),
                List.of("checked"),
                "processed",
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
