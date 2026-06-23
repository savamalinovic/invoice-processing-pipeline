package org.unibl.etf.invoice.enrichment.rate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.exceptions.JedisException;
import redis.clients.jedis.params.SetParams;

import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

public class RedisExchangeRateCache implements ExchangeRateCache {
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisExchangeRateCache.class);

    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int ttlSeconds;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final String keyPrefix;
    private final boolean passwordPresent;
    private final JedisPool jedisPool;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public RedisExchangeRateCache(EnrichmentConfig config) {
        this(
                config.getRedisHost(),
                config.getRedisPort(),
                config.getRedisDatabase(),
                config.getRedisPassword(),
                config.getRedisConnectTimeoutMs(),
                config.getRedisSocketTimeoutMs(),
                config.getRedisPoolMaxTotal(),
                config.getRedisPoolMaxIdle(),
                config.getRedisPoolMinIdle(),
                config.getExchangeRateCacheKeyPrefix(),
                config.getExchangeRateCacheTtlSeconds());
    }

    RedisExchangeRateCache(
            String redisHost,
            int redisPort,
            int redisDatabase,
            Optional<String> redisPassword,
            int redisConnectTimeoutMs,
            int redisSocketTimeoutMs,
            int redisPoolMaxTotal,
            int redisPoolMaxIdle,
            int redisPoolMinIdle,
            String keyPrefix,
            int ttlSeconds) {
        this.redisHost = requireNotBlank(redisHost, "redisHost");
        this.redisPort = requirePort(redisPort, "redisPort");
        this.redisDatabase = requireZeroOrPositive(redisDatabase, "redisDatabase");
        this.ttlSeconds = requireTtl(ttlSeconds);
        this.redisPoolMaxTotal = requirePositive(redisPoolMaxTotal, "redisPoolMaxTotal");
        this.redisPoolMaxIdle = requireZeroOrPositive(redisPoolMaxIdle, "redisPoolMaxIdle");
        if (this.redisPoolMaxIdle > this.redisPoolMaxTotal) {
            throw new IllegalArgumentException("redisPoolMaxIdle must be less than or equal to redisPoolMaxTotal");
        }
        this.redisPoolMinIdle = requireZeroOrPositive(redisPoolMinIdle, "redisPoolMinIdle");
        if (this.redisPoolMinIdle > this.redisPoolMaxIdle) {
            throw new IllegalArgumentException("redisPoolMinIdle must be less than or equal to redisPoolMaxIdle");
        }
        requirePositive(redisConnectTimeoutMs, "redisConnectTimeoutMs");
        requirePositive(redisSocketTimeoutMs, "redisSocketTimeoutMs");
        this.keyPrefix = requireNotBlank(keyPrefix, "keyPrefix");
        Optional<String> password = Objects.requireNonNull(redisPassword, "redisPassword must not be null");
        this.passwordPresent = password.isPresent();
        this.jedisPool = createPool(
                this.redisHost,
                this.redisPort,
                this.redisDatabase,
                password,
                redisConnectTimeoutMs,
                redisSocketTimeoutMs,
                this.redisPoolMaxTotal,
                this.redisPoolMaxIdle,
                this.redisPoolMinIdle);

        LOGGER.info(
                "Redis rate cache initialized host={} port={} database={} ttlSeconds={} poolMaxTotal={} poolMaxIdle={} poolMinIdle={}",
                this.redisHost,
                this.redisPort,
                this.redisDatabase,
                this.ttlSeconds,
                this.redisPoolMaxTotal,
                this.redisPoolMaxIdle,
                this.redisPoolMinIdle);
    }

    @Override
    public Optional<BigDecimal> getRateToBam(String currency, LocalDate date) throws ExchangeRateCacheException {
        String normalizedCurrency = normalizeCurrency(currency);
        LocalDate cacheDate = requireDate(date);
        ensureOpen("getRateToBam", normalizedCurrency, cacheDate);
        String key = cacheKey(normalizedCurrency, cacheDate);

        LOGGER.debug("Redis rate cache lookup currency={} date={}", normalizedCurrency, cacheDate);
        try (Jedis jedis = jedisPool.getResource()) {
            String value = jedis.get(key);
            if (value == null) {
                LOGGER.debug("Redis rate cache miss currency={} date={}", normalizedCurrency, cacheDate);
                return Optional.empty();
            }

            long ttl = jedis.ttl(key);
            if (ttl == -1L) {
                LOGGER.warn("Redis rate cache entry has no expiration currency={} date={}",
                        normalizedCurrency,
                        cacheDate);
                removeExactKey(jedis, key, normalizedCurrency, cacheDate);
                return Optional.empty();
            }
            if (ttl <= 0L) {
                LOGGER.debug("Redis rate cache miss currency={} date={}", normalizedCurrency, cacheDate);
                return Optional.empty();
            }

            BigDecimal rate = parseCachedRate(value, normalizedCurrency, cacheDate, jedis, key);
            if (rate == null) {
                return Optional.empty();
            }

            LOGGER.info("Redis rate cache hit currency={} date={}", normalizedCurrency, cacheDate);
            return Optional.of(rate);
        } catch (JedisException e) {
            throw operationFailure("getRateToBam", normalizedCurrency, cacheDate, e);
        }
    }

    @Override
    public void putRateToBam(String currency, LocalDate date, BigDecimal rateToBam)
            throws ExchangeRateCacheException {
        String normalizedCurrency = normalizeCurrency(currency);
        LocalDate cacheDate = requireDate(date);
        BigDecimal validRate = requirePositiveRate(rateToBam);
        ensureOpen("putRateToBam", normalizedCurrency, cacheDate);
        String key = cacheKey(normalizedCurrency, cacheDate);

        LOGGER.debug("Redis rate cache write currency={} date={}", normalizedCurrency, cacheDate);
        try (Jedis jedis = jedisPool.getResource()) {
            jedis.set(key, validRate.toPlainString(), SetParams.setParams().ex((long) ttlSeconds));
        } catch (JedisException e) {
            throw operationFailure("putRateToBam", normalizedCurrency, cacheDate, e);
        }
    }

    @Override
    public void remove(String currency, LocalDate date) throws ExchangeRateCacheException {
        String normalizedCurrency = normalizeCurrency(currency);
        LocalDate cacheDate = requireDate(date);
        ensureOpen("remove", normalizedCurrency, cacheDate);
        String key = cacheKey(normalizedCurrency, cacheDate);

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.del(key);
        } catch (JedisException e) {
            throw operationFailure("remove", normalizedCurrency, cacheDate, e);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        jedisPool.close();
        LOGGER.info("Redis rate cache closed");
    }

    @Override
    public String toString() {
        return "RedisExchangeRateCache{"
                + "redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", ttlSeconds=" + ttlSeconds
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", keyPrefix='" + keyPrefix + '\''
                + ", passwordPresent=" + passwordPresent
                + '}';
    }

    private static JedisPool createPool(
            String redisHost,
            int redisPort,
            int redisDatabase,
            Optional<String> redisPassword,
            int redisConnectTimeoutMs,
            int redisSocketTimeoutMs,
            int redisPoolMaxTotal,
            int redisPoolMaxIdle,
            int redisPoolMinIdle) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(redisPoolMaxTotal);
        poolConfig.setMaxIdle(redisPoolMaxIdle);
        poolConfig.setMinIdle(redisPoolMinIdle);

        DefaultJedisClientConfig.Builder clientConfigBuilder = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(redisConnectTimeoutMs)
                .socketTimeoutMillis(redisSocketTimeoutMs)
                .database(redisDatabase);
        redisPassword.ifPresent(clientConfigBuilder::password);

        return new JedisPool(poolConfig, new HostAndPort(redisHost, redisPort), clientConfigBuilder.build());
    }

    private BigDecimal parseCachedRate(
            String value,
            String currency,
            LocalDate date,
            Jedis jedis,
            String key) {
        BigDecimal rate;
        try {
            rate = new BigDecimal(value);
        } catch (NumberFormatException e) {
            LOGGER.warn("Redis rate cache malformed value currency={} date={}", currency, date);
            removeExactKey(jedis, key, currency, date);
            return null;
        }

        if (rate.signum() <= 0) {
            LOGGER.warn("Redis rate cache nonpositive value currency={} date={}", currency, date);
            removeExactKey(jedis, key, currency, date);
            return null;
        }

        return rate;
    }

    private static void removeExactKey(Jedis jedis, String key, String currency, LocalDate date) {
        try {
            jedis.del(key);
        } catch (JedisException e) {
            LOGGER.warn("Redis rate cache invalid entry cleanup failed currency={} date={}", currency, date, e);
        }
    }

    private void ensureOpen(String operation, String currency, LocalDate date) throws ExchangeRateCacheException {
        if (closed.get()) {
            throw new ExchangeRateCacheException("Redis rate cache is closed operation="
                    + operation
                    + " currency="
                    + currency
                    + " date="
                    + date);
        }
    }

    private String cacheKey(String normalizedCurrency, LocalDate date) {
        return keyPrefix + normalizedCurrency + ":" + date;
    }

    private static String normalizeCurrency(String currency) throws ExchangeRateCacheException {
        try {
            return ExchangeRateCurrency.normalize(currency);
        } catch (IllegalArgumentException e) {
            throw new ExchangeRateCacheException("Invalid currency", e);
        }
    }

    private static LocalDate requireDate(LocalDate date) throws ExchangeRateCacheException {
        if (date == null) {
            throw new ExchangeRateCacheException("date must not be null");
        }
        return date;
    }

    private static BigDecimal requirePositiveRate(BigDecimal value) throws ExchangeRateCacheException {
        if (value == null) {
            throw new ExchangeRateCacheException("rateToBam must not be null");
        }
        if (value.signum() <= 0) {
            throw new ExchangeRateCacheException("rateToBam must be greater than zero");
        }
        return value;
    }

    private static ExchangeRateCacheException operationFailure(
            String operation,
            String currency,
            LocalDate date,
            JedisException cause) {
        return new ExchangeRateCacheException("Redis rate cache operation failed operation="
                + operation
                + " currency="
                + currency
                + " date="
                + date, cause);
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static int requirePort(int value, String name) {
        if (value < 1 || value > 65535) {
            throw new IllegalArgumentException(name + " must be between 1 and 65535");
        }
        return value;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }

    private static int requireZeroOrPositive(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be zero or greater");
        }
        return value;
    }

    private static int requireTtl(int value) {
        if (value <= 0 || value > 3600) {
            throw new IllegalArgumentException("ttlSeconds must be greater than zero and no more than 3600");
        }
        return value;
    }
}
