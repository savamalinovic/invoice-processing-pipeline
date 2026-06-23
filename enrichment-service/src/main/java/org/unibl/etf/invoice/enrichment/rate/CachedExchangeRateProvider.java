package org.unibl.etf.invoice.enrichment.rate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.model.RateSource;

public class CachedExchangeRateProvider implements ExchangeRateProvider {
    private static final Logger LOGGER = LoggerFactory.getLogger(CachedExchangeRateProvider.class);

    private final ExchangeRateCache cache;
    private final ExchangeRateApi api;
    private final Clock clock;
    private final ConcurrentHashMap<RateCacheKey, KeyLock> keyLocks = new ConcurrentHashMap<>();

    public CachedExchangeRateProvider(ExchangeRateCache cache, ExchangeRateApi api, Clock clock) {
        this.cache = Objects.requireNonNull(cache, "cache must not be null");
        this.api = Objects.requireNonNull(api, "api must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ExchangeRateQuote getRateToBam(String currency) throws ExchangeRateException {
        String normalizedCurrency = OpenExchangeRateApiClient.normalizeCurrency(currency);
        LocalDate cacheDate = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        RateCacheKey key = new RateCacheKey(normalizedCurrency, cacheDate);

        ExchangeRateCacheException firstCacheFailure = null;
        Optional<BigDecimal> cachedRate;
        try {
            cachedRate = cache.getRateToBam(normalizedCurrency, cacheDate);
        } catch (ExchangeRateCacheException e) {
            firstCacheFailure = e;
            LOGGER.warn("Redis rate cache read failed, falling back to API currency={} date={}",
                    normalizedCurrency,
                    cacheDate,
                    e);
            cachedRate = Optional.empty();
        }

        if (cachedRate.isPresent()) {
            LOGGER.info("Exchange-rate provider selected CACHE source currency={} date={}",
                    normalizedCurrency,
                    cacheDate);
            return new ExchangeRateQuote(normalizedCurrency, cachedRate.orElseThrow(), RateSource.CACHE);
        }

        LOGGER.debug("Exchange-rate cache miss currency={} date={}", normalizedCurrency, cacheDate);
        KeyLock keyLock = acquireKeyLock(key);
        ExchangeRateQuote quote;
        try {
            quote = fetchWithJvmLocalSameKeyCoordination(key, firstCacheFailure);
        } finally {
            releaseKeyLock(key, keyLock);
        }

        return quote;
    }

    int localLockCount() {
        return keyLocks.size();
    }

    private ExchangeRateQuote fetchWithJvmLocalSameKeyCoordination(
            RateCacheKey key,
            ExchangeRateCacheException previousCacheFailure) throws ExchangeRateException {
        ExchangeRateCacheException cacheFailure = previousCacheFailure;

        try {
            Optional<BigDecimal> cachedRate = cache.getRateToBam(key.currency(), key.date());
            if (cachedRate.isPresent()) {
                LOGGER.info("Exchange-rate provider selected CACHE source currency={} date={}",
                        key.currency(),
                        key.date());
                return new ExchangeRateQuote(key.currency(), cachedRate.orElseThrow(), RateSource.CACHE);
            }
        } catch (ExchangeRateCacheException e) {
            cacheFailure = e;
            LOGGER.warn("Redis rate cache read failed inside same-key coordination, falling back to API currency={} date={}",
                    key.currency(),
                    key.date(),
                    e);
        }

        BigDecimal apiRate;
        try {
            apiRate = api.fetchRateToBam(key.currency());
        } catch (ExchangeRateException e) {
            if (cacheFailure != null) {
                e.addSuppressed(cacheFailure);
            }
            LOGGER.error("Exchange-rate API failed with no usable cached rate currency={} date={}",
                    key.currency(),
                    key.date(),
                    e);
            throw e;
        }

        try {
            cache.putRateToBam(key.currency(), key.date(), apiRate);
        } catch (ExchangeRateCacheException e) {
            LOGGER.warn("Redis rate cache write failed after API success currency={} date={}",
                    key.currency(),
                    key.date(),
                    e);
        }

        LOGGER.info("Exchange-rate provider selected API source currency={} date={}",
                key.currency(),
                key.date());
        return new ExchangeRateQuote(key.currency(), apiRate, RateSource.API);
    }

    private KeyLock acquireKeyLock(RateCacheKey key) {
        KeyLock keyLock = keyLocks.compute(key, (ignored, existing) -> {
            KeyLock current = existing == null ? new KeyLock() : existing;
            current.retain();
            return current;
        });
        LOGGER.debug("Exchange-rate JVM-local same-key coordination acquiring key={}", key);
        keyLock.lock();
        LOGGER.debug("Exchange-rate JVM-local same-key coordination entered key={}", key);
        return keyLock;
    }

    private void releaseKeyLock(RateCacheKey key, KeyLock keyLock) {
        try {
            keyLock.unlock();
        } finally {
            keyLocks.computeIfPresent(key, (ignored, existing) -> {
                if (existing != keyLock) {
                    return existing;
                }
                return existing.release() == 0 ? null : existing;
            });
            LOGGER.debug("Exchange-rate JVM-local same-key coordination released key={}", key);
        }
    }

    private record RateCacheKey(String currency, LocalDate date) {
    }

    private static final class KeyLock {
        private final ReentrantLock lock = new ReentrantLock();
        private int references;

        private void retain() {
            references++;
        }

        private int release() {
            references--;
            return references;
        }

        private void lock() {
            lock.lock();
        }

        private void unlock() {
            lock.unlock();
        }
    }
}
