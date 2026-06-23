package org.unibl.etf.invoice.common.notification.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

class ApprovedInvoiceNotificationJsonCodecTest {
    private final ApprovedInvoiceNotificationJsonCodec codec = new ApprovedInvoiceNotificationJsonCodec();

    @Test
    void roundTripUsesRequiredJsonShapeAndUtf8() throws Exception {
        ApprovedInvoiceNotification notification = notification("Željko Commerce", "123.4500");

        String json = new String(codec.serialize(notification), StandardCharsets.UTF_8);
        ApprovedInvoiceNotification copy = codec.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertEquals(notification, copy);
        assertTrue(json.contains("\"invoiceId\""));
        assertTrue(json.contains("\"clientName\""));
        assertTrue(json.contains("\"totalBAM\""));
        assertFalse(json.contains("\"totalBam\""));
        assertTrue(json.contains("Željko Commerce"));
        assertEquals(new BigDecimal("123.4500"), copy.getTotalBam());
        assertEquals(4, copy.getTotalBam().scale());
    }

    @Test
    void invalidStatusMalformedTrailingUnknownAndNullInputs() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new ApprovedInvoiceNotification("INV-1", "Client", BigDecimal.ONE,
                        InvoiceStatus.REJECTED, "2026-06-23T10:15:30Z"));
        assertThrows(ApprovedInvoiceNotificationJsonException.class,
                () -> codec.deserialize("{bad json".getBytes(StandardCharsets.UTF_8)));
        assertThrows(ApprovedInvoiceNotificationJsonException.class,
                () -> codec.deserialize((json(notification("Client", "1.00")) + " {}")
                        .getBytes(StandardCharsets.UTF_8)));

        String withUnknown = json(notification("Client", "1.00"))
                .replaceFirst("\\{", "{\"future\":\"ignored\",");
        assertEquals("INV-1", codec.deserialize(withUnknown.getBytes(StandardCharsets.UTF_8)).getInvoiceId());

        assertThrows(ApprovedInvoiceNotificationJsonException.class, () -> codec.serialize(null));
        assertThrows(ApprovedInvoiceNotificationJsonException.class, () -> codec.deserialize(new byte[0]));
    }

    @Test
    void safeToStringDoesNotExposeClientIdentifierOrJson() {
        String text = notification("Client", "1.00").toString();

        assertTrue(text.contains("INV-1"));
        assertTrue(text.contains("clientNamePresent=true"));
        assertFalse(text.contains("{\""));
    }

    private String json(ApprovedInvoiceNotification notification)
            throws ApprovedInvoiceNotificationJsonException {
        return new String(codec.serialize(notification), StandardCharsets.UTF_8);
    }

    private static ApprovedInvoiceNotification notification(String clientName, String totalBam) {
        return new ApprovedInvoiceNotification(
                "INV-1",
                clientName,
                new BigDecimal(totalBam),
                InvoiceStatus.APPROVED,
                "2026-06-23T10:15:30Z");
    }
}
