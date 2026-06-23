package org.unibl.etf.invoice.aggregator.repository;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.aggregator.config.AggregatorConfig;
import org.unibl.etf.invoice.aggregator.processing.InvoiceEventReducer;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;

class RedisAggregatedInvoiceRepositoryTest {
    @Test
    void constructorRejectsInvalidArguments() {
        AggregatorConfig config = new AggregatorConfig();
        AggregatedInvoiceRecordJsonCodec codec = new AggregatedInvoiceRecordJsonCodec();
        InvoiceEventReducer reducer = new InvoiceEventReducer(Clock.systemUTC());

        assertThrows(NullPointerException.class, () -> new RedisAggregatedInvoiceRepository(null, codec, reducer));
        assertThrows(NullPointerException.class, () -> new RedisAggregatedInvoiceRepository(config, null, reducer));
        assertThrows(NullPointerException.class, () -> new RedisAggregatedInvoiceRepository(config, codec, null));
    }

    @Test
    void closeIsIdempotentAndOperationsAfterCloseFailClearly() throws Exception {
        RedisAggregatedInvoiceRepository repository = new RedisAggregatedInvoiceRepository(
                new AggregatorConfig(),
                new AggregatedInvoiceRecordJsonCodec(),
                new InvoiceEventReducer(Clock.fixed(Instant.parse("2026-06-22T12:00:00Z"), ZoneOffset.UTC)));

        repository.close();
        repository.close();

        AggregatedInvoiceRepositoryException exception = assertThrows(
                AggregatedInvoiceRepositoryException.class,
                () -> repository.findById("INV-1"));
        assertTrue(exception.getMessage().contains("closed"));
    }

    @Test
    void invalidInvoiceIdsAreRejectedBeforeRedisAccess() throws Exception {
        RedisAggregatedInvoiceRepository repository = new RedisAggregatedInvoiceRepository(
                new AggregatorConfig(),
                new AggregatedInvoiceRecordJsonCodec(),
                new InvoiceEventReducer(Clock.systemUTC()));

        try {
            assertThrows(AggregatedInvoiceRepositoryException.class, () -> repository.findById(null));
            assertThrows(AggregatedInvoiceRepositoryException.class, () -> repository.findById("   "));
        } finally {
            repository.close();
        }
    }

    @Test
    void textualOutputDoesNotExposePassword() {
        String previous = System.getProperty("redis.password");
        System.setProperty("redis.password", "super-secret");
        try {
            RedisAggregatedInvoiceRepository repository = new RedisAggregatedInvoiceRepository(
                    new AggregatorConfig(),
                    new AggregatedInvoiceRecordJsonCodec(),
                    new InvoiceEventReducer(Clock.systemUTC()));
            try {
                String text = repository.toString();

                assertFalse(text.contains("super-secret"));
                assertTrue(text.contains("passwordPresent=true"));
            } finally {
                repository.close();
            }
        } finally {
            if (previous == null) {
                System.clearProperty("redis.password");
            } else {
                System.setProperty("redis.password", previous);
            }
        }
    }
}
