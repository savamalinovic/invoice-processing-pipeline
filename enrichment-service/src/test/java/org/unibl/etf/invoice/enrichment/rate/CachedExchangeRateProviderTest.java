package org.unibl.etf.invoice.enrichment.rate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.model.RateSource;

class CachedExchangeRateProviderTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-06-23T23:15:00Z"),
            ZoneId.of("Europe/Sarajevo"));
    private static final LocalDate EXPECTED_UTC_DATE = LocalDate.of(2026, 6, 23);

    @Test
    void cacheHitReturnsCacheAndDoesNotCallApi() throws Exception {
        FakeCache cache = new FakeCache();
        cache.putExisting("EUR", EXPECTED_UTC_DATE, new BigDecimal("1.95583"));
        CountingApi api = new CountingApi(new BigDecimal("2.0"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        ExchangeRateQuote quote = provider.getRateToBam("EUR");

        assertEquals("EUR", quote.getCurrency());
        assertEquals(new BigDecimal("1.95583"), quote.getRateToBam());
        assertEquals(RateSource.CACHE, quote.getRateSource());
        assertEquals(0, api.calls());
    }

    @Test
    void cacheMissCallsApiStoresResultAndReturnsApi() throws Exception {
        FakeCache cache = new FakeCache();
        CountingApi api = new CountingApi(new BigDecimal("1.9"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        ExchangeRateQuote quote = provider.getRateToBam("EUR");

        assertEquals(RateSource.API, quote.getRateSource());
        assertEquals(new BigDecimal("1.9"), quote.getRateToBam());
        assertEquals(1, api.calls());
        assertEquals(new BigDecimal("1.9"), cache.getExisting("EUR", EXPECTED_UTC_DATE));
    }

    @Test
    void cacheReadFailureFallsBackToApi() throws Exception {
        FakeCache cache = new FakeCache();
        cache.failReads = true;
        CountingApi api = new CountingApi(new BigDecimal("1.9"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        ExchangeRateQuote quote = provider.getRateToBam("EUR");

        assertEquals(RateSource.API, quote.getRateSource());
        assertEquals(new BigDecimal("1.9"), quote.getRateToBam());
        assertEquals(1, api.calls());
    }

    @Test
    void cacheWriteFailureStillReturnsApiResult() throws Exception {
        FakeCache cache = new FakeCache();
        cache.failWrites = true;
        CountingApi api = new CountingApi(new BigDecimal("1.9"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        ExchangeRateQuote quote = provider.getRateToBam("EUR");

        assertEquals(RateSource.API, quote.getRateSource());
        assertEquals(new BigDecimal("1.9"), quote.getRateToBam());
        assertEquals(1, api.calls());
    }

    @Test
    void apiFailureWithNoCachedValueThrows() {
        FakeCache cache = new FakeCache();
        ExchangeRateException failure = new ExchangeRateException("API unavailable");
        FailingApi api = new FailingApi(failure);
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> provider.getRateToBam("EUR"));

        assertEquals(failure, exception);
    }

    @Test
    void cacheFailureContextIsSuppressedWhenApiAlsoFails() {
        FakeCache cache = new FakeCache();
        cache.failReads = true;
        ExchangeRateException failure = new ExchangeRateException("API unavailable");
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, new FailingApi(failure), FIXED_CLOCK);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> provider.getRateToBam("EUR"));

        assertEquals(failure, exception);
        assertTrue(exception.getSuppressed().length > 0);
    }

    @Test
    void fixedClockDeterminesExactUtcCacheDate() throws Exception {
        FakeCache cache = new FakeCache();
        CountingApi api = new CountingApi(new BigDecimal("1.9"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        provider.getRateToBam("EUR");

        assertEquals(EXPECTED_UTC_DATE, cache.lastPutDate);
    }

    @Test
    void lowercaseCurrenciesUseCanonicalUppercaseKeys() throws Exception {
        FakeCache cache = new FakeCache();
        CountingApi api = new CountingApi(new BigDecimal("1.9"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        ExchangeRateQuote quote = provider.getRateToBam(" eur ");

        assertEquals("EUR", quote.getCurrency());
        assertEquals("EUR", cache.lastGetCurrency);
        assertEquals("EUR", cache.lastPutCurrency);
    }

    @Test
    void simultaneousSameKeyRequestsCauseOnlyOneApiFetch() throws Exception {
        FakeCache cache = new FakeCache();
        SlowCountingApi api = new SlowCountingApi(new BigDecimal("1.9"), 200);
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);
        ExecutorService executor = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ExchangeRateQuote>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return provider.getRateToBam("EUR");
                }));
            }
            start.countDown();

            for (Future<ExchangeRateQuote> future : futures) {
                assertEquals(new BigDecimal("1.9"), future.get(2, TimeUnit.SECONDS).getRateToBam());
            }

            assertEquals(1, api.calls());
            assertEquals(0, provider.localLockCount());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void requestsForDifferentCurrenciesProceedIndependently() throws Exception {
        FakeCache cache = new FakeCache();
        CoordinatedApi api = new CoordinatedApi();
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ExchangeRateQuote> eur = executor.submit(call(provider, "EUR"));
            Future<ExchangeRateQuote> usd = executor.submit(call(provider, "USD"));

            assertEquals(RateSource.API, eur.get(2, TimeUnit.SECONDS).getRateSource());
            assertEquals(RateSource.API, usd.get(2, TimeUnit.SECONDS).getRateSource());
            assertEquals(2, api.calls());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void lockBookkeepingIsCleanedAfterSuccess() throws Exception {
        FakeCache cache = new FakeCache();
        CountingApi api = new CountingApi(new BigDecimal("1.9"));
        CachedExchangeRateProvider provider = new CachedExchangeRateProvider(cache, api, FIXED_CLOCK);

        provider.getRateToBam("EUR");

        assertEquals(0, provider.localLockCount());
    }

    private static Callable<ExchangeRateQuote> call(CachedExchangeRateProvider provider, String currency) {
        return () -> provider.getRateToBam(currency);
    }

    private static final class FakeCache implements ExchangeRateCache {
        private final Map<String, BigDecimal> values = new ConcurrentHashMap<>();
        private volatile boolean failReads;
        private volatile boolean failWrites;
        private volatile String lastGetCurrency;
        private volatile String lastPutCurrency;
        private volatile LocalDate lastPutDate;

        @Override
        public Optional<BigDecimal> getRateToBam(String currency, LocalDate date) throws ExchangeRateCacheException {
            lastGetCurrency = currency;
            if (failReads) {
                throw new ExchangeRateCacheException("read failed");
            }
            return Optional.ofNullable(values.get(key(currency, date)));
        }

        @Override
        public void putRateToBam(String currency, LocalDate date, BigDecimal rateToBam)
                throws ExchangeRateCacheException {
            lastPutCurrency = currency;
            lastPutDate = date;
            if (failWrites) {
                throw new ExchangeRateCacheException("write failed");
            }
            values.put(key(currency, date), rateToBam);
        }

        @Override
        public void remove(String currency, LocalDate date) {
            values.remove(key(currency, date));
        }

        @Override
        public void close() {
        }

        private void putExisting(String currency, LocalDate date, BigDecimal value) {
            values.put(key(currency, date), value);
        }

        private BigDecimal getExisting(String currency, LocalDate date) {
            return values.get(key(currency, date));
        }

        private static String key(String currency, LocalDate date) {
            return currency + ":" + date;
        }
    }

    private static class CountingApi implements ExchangeRateApi {
        private final BigDecimal value;
        private final AtomicInteger calls = new AtomicInteger();

        CountingApi(BigDecimal value) {
            this.value = value;
        }

        @Override
        public BigDecimal fetchRateToBam(String currency) {
            calls.incrementAndGet();
            return value;
        }

        int calls() {
            return calls.get();
        }
    }

    private static final class SlowCountingApi extends CountingApi {
        private final long delayMs;

        private SlowCountingApi(BigDecimal value, long delayMs) {
            super(value);
            this.delayMs = delayMs;
        }

        @Override
        public BigDecimal fetchRateToBam(String currency) {
            BigDecimal value = super.fetchRateToBam(currency);
            try {
                TimeUnit.MILLISECONDS.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return value;
        }
    }

    private static final class FailingApi implements ExchangeRateApi {
        private final ExchangeRateException failure;

        private FailingApi(ExchangeRateException failure) {
            this.failure = failure;
        }

        @Override
        public BigDecimal fetchRateToBam(String currency) throws ExchangeRateException {
            throw failure;
        }
    }

    private static final class CoordinatedApi implements ExchangeRateApi {
        private final CountDownLatch bothStarted = new CountDownLatch(2);
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public BigDecimal fetchRateToBam(String currency) throws ExchangeRateException {
            calls.incrementAndGet();
            bothStarted.countDown();
            try {
                if (!bothStarted.await(1, TimeUnit.SECONDS)) {
                    throw new ExchangeRateException("different currency requests did not proceed concurrently");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExchangeRateException("interrupted", e);
            }
            return "EUR".equals(currency) ? new BigDecimal("1.9") : new BigDecimal("1.7");
        }

        int calls() {
            return calls.get();
        }
    }
}
