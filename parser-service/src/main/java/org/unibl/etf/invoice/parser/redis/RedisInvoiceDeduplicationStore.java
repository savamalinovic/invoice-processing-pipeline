package org.unibl.etf.invoice.parser.redis;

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

import org.unibl.etf.invoice.parser.config.ParserConfig;

public class RedisInvoiceDeduplicationStore implements InvoiceDeduplicationStore {
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisInvoiceDeduplicationStore.class);
    private static final String REGISTERED_VALUE = "1";
    private static final String REDIS_SUCCESS = "OK";

    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final String keyPrefix;
    private final boolean passwordPresent;
    private final JedisPool jedisPool;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public RedisInvoiceDeduplicationStore(ParserConfig config) {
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
                config.getRedisKeyDedupPrefix());
    }

    RedisInvoiceDeduplicationStore(
            String redisHost,
            int redisPort,
            int redisDatabase,
            Optional<String> redisPassword,
            int redisConnectTimeoutMs,
            int redisSocketTimeoutMs,
            int redisPoolMaxTotal,
            int redisPoolMaxIdle,
            int redisPoolMinIdle,
            String keyPrefix) {
        this.redisHost = requireNotBlank(redisHost, "redisHost");
        this.redisPort = requirePort(redisPort, "redisPort");
        this.redisDatabase = requireZeroOrPositive(redisDatabase, "redisDatabase");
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
                "Redis deduplication store initialized host={} port={} database={} poolMaxTotal={} poolMaxIdle={} poolMinIdle={}",
                this.redisHost,
                this.redisPort,
                this.redisDatabase,
                this.redisPoolMaxTotal,
                this.redisPoolMaxIdle,
                this.redisPoolMinIdle);
    }

    @Override
    public boolean tryRegister(String invoiceId) throws InvoiceDeduplicationException {
        String normalizedInvoiceId = normalizeInvoiceId(invoiceId);
        ensureOpen("tryRegister", normalizedInvoiceId);
        String key = deduplicationKey(normalizedInvoiceId);

        LOGGER.debug("Redis deduplication registration attempted invoiceId={}", normalizedInvoiceId);
        try (Jedis jedis = jedisPool.getResource()) {
            String result = jedis.set(key, REGISTERED_VALUE, SetParams.setParams().nx());
            if (REDIS_SUCCESS.equals(result)) {
                LOGGER.debug("Redis deduplication registration succeeded invoiceId={}", normalizedInvoiceId);
                return true;
            }

            LOGGER.info("Duplicate invoice ID detected invoiceId={}", normalizedInvoiceId);
            return false;
        } catch (JedisException e) {
            LOGGER.error(
                    "Redis infrastructure failure operation=tryRegister invoiceId={}",
                    normalizedInvoiceId,
                    e);
            throw operationFailure("tryRegister", normalizedInvoiceId, e);
        }
    }

    @Override
    public void remove(String invoiceId) throws InvoiceDeduplicationException {
        String normalizedInvoiceId = normalizeInvoiceId(invoiceId);
        ensureOpen("remove", normalizedInvoiceId);
        String key = deduplicationKey(normalizedInvoiceId);

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.del(key);
            LOGGER.debug("Redis deduplication registration removed invoiceId={}", normalizedInvoiceId);
        } catch (JedisException e) {
            LOGGER.error(
                    "Redis infrastructure failure operation=remove invoiceId={}",
                    normalizedInvoiceId,
                    e);
            throw operationFailure("remove", normalizedInvoiceId, e);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        jedisPool.close();
        LOGGER.info("Redis deduplication store closed");
    }

    @Override
    public String toString() {
        return "RedisInvoiceDeduplicationStore{"
                + "redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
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

    private void ensureOpen(String operation, String invoiceId) throws InvoiceDeduplicationException {
        if (closed.get()) {
            throw new InvoiceDeduplicationException("Redis deduplication store is closed operation="
                    + operation
                    + " invoiceId="
                    + invoiceId);
        }
    }

    private String deduplicationKey(String invoiceId) {
        return keyPrefix + invoiceId;
    }

    private static InvoiceDeduplicationException operationFailure(
            String operation,
            String invoiceId,
            JedisException cause) {
        return new InvoiceDeduplicationException(
                "Redis deduplication operation failed operation=" + operation + " invoiceId=" + invoiceId,
                cause);
    }

    private static String normalizeInvoiceId(String invoiceId) {
        if (invoiceId == null) {
            throw new IllegalArgumentException("invoiceId must not be null");
        }

        String normalized = invoiceId.trim();
        if (normalized.isBlank()) {
            throw new IllegalArgumentException("invoiceId must not be blank");
        }

        return normalized;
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
}
