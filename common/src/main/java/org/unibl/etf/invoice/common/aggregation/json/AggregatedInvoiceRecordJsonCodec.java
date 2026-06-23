package org.unibl.etf.invoice.common.aggregation.json;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;

public class AggregatedInvoiceRecordJsonCodec {
    private final ObjectMapper objectMapper;

    public AggregatedInvoiceRecordJsonCodec() {
        this.objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public byte[] serialize(AggregatedInvoiceRecord record) throws AggregatedInvoiceRecordJsonException {
        if (record == null) {
            throw new AggregatedInvoiceRecordJsonException("Aggregated invoice record must not be null");
        }

        try {
            return objectMapper.writeValueAsBytes(record);
        } catch (JsonProcessingException e) {
            throw new AggregatedInvoiceRecordJsonException(
                    "Could not serialize aggregated invoice record to JSON",
                    e);
        }
    }

    public AggregatedInvoiceRecord deserialize(byte[] json) throws AggregatedInvoiceRecordJsonException {
        if (json == null || json.length == 0) {
            throw new AggregatedInvoiceRecordJsonException(
                    "Aggregated invoice record JSON must not be null or empty");
        }

        try {
            return objectMapper.readValue(json, AggregatedInvoiceRecord.class);
        } catch (IOException e) {
            throw new AggregatedInvoiceRecordJsonException(
                    "Could not deserialize aggregated invoice record JSON",
                    e);
        }
    }
}
