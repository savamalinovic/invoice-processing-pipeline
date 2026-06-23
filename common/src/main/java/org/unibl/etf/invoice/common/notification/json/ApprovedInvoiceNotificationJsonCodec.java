package org.unibl.etf.invoice.common.notification.json;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public class ApprovedInvoiceNotificationJsonCodec {
    private final ObjectMapper objectMapper;

    public ApprovedInvoiceNotificationJsonCodec() {
        this.objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public byte[] serialize(ApprovedInvoiceNotification notification)
            throws ApprovedInvoiceNotificationJsonException {
        if (notification == null) {
            throw new ApprovedInvoiceNotificationJsonException("Approved invoice notification must not be null");
        }

        try {
            return objectMapper.writeValueAsBytes(notification);
        } catch (JsonProcessingException e) {
            throw new ApprovedInvoiceNotificationJsonException(
                    "Could not serialize approved invoice notification to JSON",
                    e);
        }
    }

    public ApprovedInvoiceNotification deserialize(byte[] json)
            throws ApprovedInvoiceNotificationJsonException {
        if (json == null || json.length == 0) {
            throw new ApprovedInvoiceNotificationJsonException(
                    "Approved invoice notification JSON must not be null or empty");
        }

        try {
            return objectMapper.readValue(json, ApprovedInvoiceNotification.class);
        } catch (IOException | IllegalArgumentException e) {
            throw new ApprovedInvoiceNotificationJsonException(
                    "Could not deserialize approved invoice notification JSON",
                    e);
        }
    }
}
