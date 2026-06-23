package org.unibl.etf.invoice.restapi.repository;

import static org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException.Category.CORRUPT_DATA;
import static org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException.Category.INVALID_ARGUMENT;
import static org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException.Category.UNAVAILABLE;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonException;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.restapi.config.RestApiConfig;

public final class RedisInvoiceQueryRepository implements InvoiceQueryRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisInvoiceQueryRepository.class);
    private static final String CLIENT_FIELD_TOTAL_BAM = "totalBAM";
    private static final String CLIENT_FIELD_COUNT = "count";
    private static final String CLIENT_FIELD_LAST_INVOICE_ID = "lastInvoiceId";
    private static final String CLIENT_FIELD_LAST_UPDATED = "lastUpdated";

    private final String redisHost;
    private final int redisPort;
    private final int redisDatabase;
    private final int redisPoolMaxTotal;
    private final int redisPoolMaxIdle;
    private final int redisPoolMinIdle;
    private final String invoiceKeyPrefix;
    private final String clientKeyPrefix;
    private final String allIndexName;
    private final String statusIndexPrefix;
    private final boolean passwordPresent;
    private final AggregatedInvoiceRecordJsonCodec codec;
    private final JedisPool jedisPool;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public RedisInvoiceQueryRepository(RestApiConfig config, AggregatedInvoiceRecordJsonCodec codec) {
        Objects.requireNonNull(config, "config must not be null");
        this.redisHost = requireNotBlank(config.getRedisHost(), "redisHost");
        this.redisPort = requirePort(config.getRedisPort(), "redisPort");
        this.redisDatabase = requireZeroOrPositive(config.getRedisDatabase(), "redisDatabase");
        requirePositive(config.getRedisConnectTimeoutMs(), "redisConnectTimeoutMs");
        requirePositive(config.getRedisSocketTimeoutMs(), "redisSocketTimeoutMs");
        this.redisPoolMaxTotal = requirePositive(config.getRedisPoolMaxTotal(), "redisPoolMaxTotal");
        this.redisPoolMaxIdle = requireZeroOrPositive(config.getRedisPoolMaxIdle(), "redisPoolMaxIdle");
        if (redisPoolMaxIdle > redisPoolMaxTotal) {
            throw new IllegalArgumentException("redisPoolMaxIdle must be less than or equal to redisPoolMaxTotal");
        }
        this.redisPoolMinIdle = requireZeroOrPositive(config.getRedisPoolMinIdle(), "redisPoolMinIdle");
        if (redisPoolMinIdle > redisPoolMaxIdle) {
            throw new IllegalArgumentException("redisPoolMinIdle must be less than or equal to redisPoolMaxIdle");
        }
        this.invoiceKeyPrefix = requireNotBlank(config.getRedisKeyInvoicePrefix(), "invoiceKeyPrefix");
        this.clientKeyPrefix = requireNotBlank(config.getRedisKeyClientPrefix(), "clientKeyPrefix");
        this.allIndexName = requireNotBlank(config.getRedisIndexAll(), "allIndexName");
        this.statusIndexPrefix = requireNotBlank(config.getRedisIndexStatusPrefix(), "statusIndexPrefix");
        this.passwordPresent = config.getRedisPassword().isPresent();
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.jedisPool = createPool(config);

        LOGGER.info(
                "Redis query repository initialized host={} port={} database={} poolMaxTotal={} poolMaxIdle={} poolMinIdle={}",
                redisHost,
                redisPort,
                redisDatabase,
                redisPoolMaxTotal,
                redisPoolMaxIdle,
                redisPoolMinIdle);
    }

    @Override
    public List<AggregatedInvoiceRecord> findAll() throws InvoiceQueryRepositoryException {
        ensureOpen("findAll");
        try (Jedis jedis = jedisPool.getResource()) {
            LOGGER.debug("Redis index query index={}", allIndexName);
            List<String> invoiceIds = jedis.zrevrange(allIndexName, 0, -1);
            List<AggregatedInvoiceRecord> records = loadIndexedRecords(jedis, invoiceIds, null);
            LOGGER.info("REST invoice list loaded count={} statusFilter=none", records.size());
            return records;
        } catch (JedisException e) {
            LOGGER.error("Redis connection failure operation=findAll", e);
            throw unavailable("Redis invoice query failed", e);
        }
    }

    @Override
    public List<AggregatedInvoiceRecord> findByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException {
        if (status == null) {
            throw invalidArgument("status must not be null");
        }
        ensureOpen("findByStatus");
        String indexName = statusIndex(status);
        try (Jedis jedis = jedisPool.getResource()) {
            LOGGER.debug("Redis index query index={} status={}", indexName, status);
            List<String> invoiceIds = jedis.zrevrange(indexName, 0, -1);
            List<AggregatedInvoiceRecord> records = loadIndexedRecords(jedis, invoiceIds, status);
            LOGGER.info("REST invoice list loaded count={} statusFilter={}", records.size(), status);
            return records;
        } catch (JedisException e) {
            LOGGER.error("Redis connection failure operation=findByStatus status={}", status, e);
            throw unavailable("Redis invoice status query failed", e);
        }
    }

    @Override
    public Optional<AggregatedInvoiceRecord> findById(String invoiceId) throws InvoiceQueryRepositoryException {
        String normalizedInvoiceId = normalizeRequired(invoiceId, "invoiceId");
        ensureOpen("findById");
        try (Jedis jedis = jedisPool.getResource()) {
            String json = jedis.get(invoiceKey(normalizedInvoiceId));
            if (json == null) {
                LOGGER.warn("Invoice lookup not found invoiceId={}", normalizedInvoiceId);
                return Optional.empty();
            }
            AggregatedInvoiceRecord record = deserialize(json, normalizedInvoiceId);
            if (!normalizedInvoiceId.equals(record.getInvoiceId())) {
                LOGGER.error("Corrupt Redis value reason=invoice-id-mismatch invoiceId={}", normalizedInvoiceId);
                throw corrupt("Stored invoice record does not match requested invoice ID");
            }
            LOGGER.info("Invoice lookup succeeded invoiceId={}", normalizedInvoiceId);
            return Optional.of(record);
        } catch (JedisException e) {
            LOGGER.error("Redis connection failure operation=findById invoiceId={}", normalizedInvoiceId, e);
            throw unavailable("Redis invoice lookup failed", e);
        }
    }

    @Override
    public Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib)
            throws InvoiceQueryRepositoryException {
        String normalizedJib = normalizeRequired(jib, "jib");
        ensureOpen("findClientSummaryByJib");
        try (Jedis jedis = jedisPool.getResource()) {
            Map<String, String> fields = jedis.hgetAll(clientKey(normalizedJib));
            if (fields == null || fields.isEmpty()) {
                LOGGER.warn("Client summary lookup not found");
                return Optional.empty();
            }
            ClientInvoiceSummary summary = parseClientSummary(normalizedJib, fields);
            LOGGER.info("Client summary lookup succeeded count={}", summary.getCount());
            return Optional.of(summary);
        } catch (JedisException e) {
            LOGGER.error("Redis connection failure operation=findClientSummaryByJib", e);
            throw unavailable("Redis client summary lookup failed", e);
        }
    }

    @Override
    public long countByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException {
        if (status == null) {
            throw invalidArgument("status must not be null");
        }
        ensureOpen("countByStatus");
        try (Jedis jedis = jedisPool.getResource()) {
            return jedis.zcard(statusIndex(status));
        } catch (JedisException e) {
            LOGGER.error("Redis connection failure operation=countByStatus status={}", status, e);
            throw unavailable("Redis status count failed", e);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        jedisPool.close();
        LOGGER.info("Redis query repository closed");
    }

    @Override
    public String toString() {
        return "RedisInvoiceQueryRepository{"
                + "redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", invoiceKeyPrefix='" + invoiceKeyPrefix + '\''
                + ", clientKeyPrefix='" + clientKeyPrefix + '\''
                + ", allIndexName='" + allIndexName + '\''
                + ", statusIndexPrefix='" + statusIndexPrefix + '\''
                + ", passwordPresent=" + passwordPresent
                + '}';
    }

    private List<AggregatedInvoiceRecord> loadIndexedRecords(
            Jedis jedis,
            List<String> invoiceIds,
            InvoiceStatus expectedStatus) throws InvoiceQueryRepositoryException {
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return List.of();
        }
        List<String> keys = new ArrayList<>(invoiceIds.size());
        for (String invoiceId : invoiceIds) {
            keys.add(invoiceKey(normalizeRequired(invoiceId, "indexed invoiceId")));
        }
        LOGGER.debug("Redis MGET batch size={}", keys.size());
        List<String> values = jedis.mget(keys.toArray(String[]::new));
        if (values.size() != invoiceIds.size()) {
            LOGGER.error("Corrupt Redis index reason=mget-size-mismatch");
            throw corrupt("Redis invoice index returned an inconsistent result");
        }
        List<AggregatedInvoiceRecord> records = new ArrayList<>(invoiceIds.size());
        for (int i = 0; i < values.size(); i++) {
            String invoiceId = invoiceIds.get(i);
            String value = values.get(i);
            if (value == null) {
                LOGGER.warn("Missing indexed Redis record invoiceId={}", invoiceId);
                throw corrupt("Redis invoice index references a missing invoice record");
            }
            AggregatedInvoiceRecord record = deserialize(value, invoiceId);
            if (!invoiceId.equals(record.getInvoiceId())) {
                LOGGER.error("Corrupt Redis value reason=indexed-id-mismatch invoiceId={}", invoiceId);
                throw corrupt("Indexed invoice record does not match index member");
            }
            if (expectedStatus != null && record.getStatus() != expectedStatus) {
                LOGGER.warn("Corrupt Redis status index invoiceId={} expectedStatus={} actualStatus={}",
                        invoiceId,
                        expectedStatus,
                        record.getStatus());
                throw corrupt("Redis status index references an invoice with a different status");
            }
            records.add(record);
        }
        LOGGER.debug("Redis indexed records loaded count={}", records.size());
        return Collections.unmodifiableList(records);
    }

    private ClientInvoiceSummary parseClientSummary(String jib, Map<String, String> fields)
            throws InvoiceQueryRepositoryException {
        if (fields.size() != 4
                || !fields.containsKey(CLIENT_FIELD_TOTAL_BAM)
                || !fields.containsKey(CLIENT_FIELD_COUNT)
                || !fields.containsKey(CLIENT_FIELD_LAST_INVOICE_ID)
                || !fields.containsKey(CLIENT_FIELD_LAST_UPDATED)) {
            LOGGER.error("Corrupt client summary in Redis reason=incomplete-or-extra-fields");
            throw corrupt("Corrupt client summary hash");
        }
        try {
            BigDecimal totalBam = new BigDecimal(requireHashField(fields, CLIENT_FIELD_TOTAL_BAM));
            if (totalBam.compareTo(BigDecimal.ZERO) < 0) {
                throw new NumberFormatException("negative totalBAM");
            }
            long count = Long.parseLong(requireHashField(fields, CLIENT_FIELD_COUNT));
            if (count < 0) {
                throw new NumberFormatException("negative count");
            }
            String lastInvoiceId = normalizedOptionalHashField(fields, CLIENT_FIELD_LAST_INVOICE_ID);
            String lastUpdated = normalizedOptionalHashField(fields, CLIENT_FIELD_LAST_UPDATED);
            if (count > 0) {
                if (lastInvoiceId == null) {
                    throw new IllegalArgumentException("lastInvoiceId must be nonblank when count is positive");
                }
                if (lastUpdated == null) {
                    throw new IllegalArgumentException("lastUpdated must be nonblank when count is positive");
                }
                Instant.parse(lastUpdated);
            }
            return new ClientInvoiceSummary(jib, totalBam, count, lastInvoiceId, lastUpdated);
        } catch (DateTimeParseException | IllegalArgumentException e) {
            LOGGER.error("Corrupt client summary in Redis", e);
            throw new InvoiceQueryRepositoryException("Corrupt client summary hash", e, CORRUPT_DATA);
        }
    }

    private AggregatedInvoiceRecord deserialize(String json, String invoiceId)
            throws InvoiceQueryRepositoryException {
        try {
            return codec.deserialize(json.getBytes(StandardCharsets.UTF_8));
        } catch (AggregatedInvoiceRecordJsonException e) {
            LOGGER.error("Corrupt Redis value reason=malformed-json invoiceId={}", invoiceId, e);
            throw new InvoiceQueryRepositoryException("Corrupt aggregated invoice record", e, CORRUPT_DATA);
        } catch (IllegalArgumentException e) {
            LOGGER.error("Corrupt Redis value reason=invalid-record invoiceId={}", invoiceId, e);
            throw new InvoiceQueryRepositoryException("Corrupt aggregated invoice record", e, CORRUPT_DATA);
        }
    }

    private void ensureOpen(String operation) throws InvoiceQueryRepositoryException {
        if (closed.get()) {
            throw new InvoiceQueryRepositoryException(
                    "Redis invoice query repository is closed operation=" + operation,
                    UNAVAILABLE);
        }
    }

    private String invoiceKey(String invoiceId) {
        return invoiceKeyPrefix + invoiceId;
    }

    private String clientKey(String jib) {
        return clientKeyPrefix + jib;
    }

    private String statusIndex(InvoiceStatus status) {
        return statusIndexPrefix + status.name();
    }

    private static String normalizeRequired(String value, String name) throws InvoiceQueryRepositoryException {
        if (value == null) {
            throw new InvoiceQueryRepositoryException(name + " must not be null", INVALID_ARGUMENT);
        }
        String normalized = value.trim();
        if (normalized.isBlank()) {
            throw new InvoiceQueryRepositoryException(name + " must not be blank", INVALID_ARGUMENT);
        }
        return normalized;
    }

    private static String requireHashField(Map<String, String> fields, String field)
            throws InvoiceQueryRepositoryException {
        String value = fields.get(field);
        if (value == null || value.isBlank()) {
            throw corrupt("Corrupt client summary hash");
        }
        return value.trim();
    }

    private static String normalizedOptionalHashField(Map<String, String> fields, String field) {
        String value = fields.get(field);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    private static InvoiceQueryRepositoryException unavailable(String message, Throwable cause) {
        return new InvoiceQueryRepositoryException(message, cause, UNAVAILABLE);
    }

    private static InvoiceQueryRepositoryException invalidArgument(String message) {
        return new InvoiceQueryRepositoryException(message, INVALID_ARGUMENT);
    }

    private static InvoiceQueryRepositoryException corrupt(String message) {
        return new InvoiceQueryRepositoryException(message, CORRUPT_DATA);
    }

    private static JedisPool createPool(RestApiConfig config) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(config.getRedisPoolMaxTotal());
        poolConfig.setMaxIdle(config.getRedisPoolMaxIdle());
        poolConfig.setMinIdle(config.getRedisPoolMinIdle());

        DefaultJedisClientConfig.Builder clientConfigBuilder = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(config.getRedisConnectTimeoutMs())
                .socketTimeoutMillis(config.getRedisSocketTimeoutMs())
                .database(config.getRedisDatabase());
        config.getRedisPassword().ifPresent(clientConfigBuilder::password);

        return new JedisPool(
                poolConfig,
                new HostAndPort(config.getRedisHost(), config.getRedisPort()),
                clientConfigBuilder.build());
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
