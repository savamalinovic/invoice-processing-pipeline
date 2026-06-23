package org.unibl.etf.invoice.enrichment.rate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RedisExchangeRateCacheTest {
    private RedisExchangeRateCache cache;

    @AfterEach
    void closeCache() {
        if (cache != null) {
            cache.close();
        }
    }

    @Test
    void closeIsIdempotent() {
        cache = cache();

        assertDoesNotThrow(cache::close);
        assertDoesNotThrow(cache::close);
    }

    @Test
    void operationAfterCloseIsRejectedBeforeBorrowingRedisConnection() {
        cache = cache();
        cache.close();

        LocalDate date = LocalDate.of(2026, 6, 23);
        assertThrows(ExchangeRateCacheException.class, () -> cache.getRateToBam("EUR", date));
        assertThrows(ExchangeRateCacheException.class,
                () -> cache.putRateToBam("EUR", date, BigDecimal.ONE));
        assertThrows(ExchangeRateCacheException.class, () -> cache.remove("EUR", date));
    }

    @Test
    void textualOutputDoesNotExposePassword() {
        cache = cache(Optional.of("redis-secret"));

        String text = cache.toString();

        assertFalse(text.contains("redis-secret"));
        assertTrue(text.contains("passwordPresent=true"));
    }

    @Test
    void invalidConstructorArgumentsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RedisExchangeRateCache(
                "127.0.0.1",
                6379,
                0,
                Optional.empty(),
                2000,
                2000,
                4,
                2,
                0,
                "rate:",
                3601));
    }

    private static RedisExchangeRateCache cache() {
        return cache(Optional.empty());
    }

    private static RedisExchangeRateCache cache(Optional<String> password) {
        return new RedisExchangeRateCache(
                "127.0.0.1",
                6379,
                0,
                password,
                2000,
                2000,
                4,
                2,
                0,
                "rate:test:",
                60);
    }
}
