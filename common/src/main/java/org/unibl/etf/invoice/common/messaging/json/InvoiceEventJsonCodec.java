package org.unibl.etf.invoice.common.messaging.json;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public class InvoiceEventJsonCodec {
    private final ObjectMapper objectMapper;

    public InvoiceEventJsonCodec() {
        this.objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public byte[] serialize(InvoiceEvent event) throws InvoiceEventJsonException {
        if (event == null) {
            throw new InvoiceEventJsonException("Invoice event must not be null");
        }

        try {
            return objectMapper.writeValueAsBytes(event);
        } catch (JsonProcessingException e) {
            throw new InvoiceEventJsonException("Could not serialize invoice event to JSON", e);
        }
    }

    public InvoiceEvent deserialize(byte[] json) throws InvoiceEventJsonException {
        if (json == null || json.length == 0) {
            throw new InvoiceEventJsonException("Invoice event JSON must not be null or empty");
        }

        try {
            return objectMapper.readValue(json, InvoiceEvent.class);
        } catch (IOException e) {
            throw new InvoiceEventJsonException("Could not deserialize invoice event JSON", e);
        }
    }
}
