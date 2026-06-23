package org.unibl.etf.invoice.aggregator.repository;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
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
import redis.clients.jedis.Transaction;
import redis.clients.jedis.exceptions.JedisException;

import org.unibl.etf.invoice.aggregator.config.AggregatorConfig;
import org.unibl.etf.invoice.aggregator.processing.AggregationOutcome;
import org.unibl.etf.invoice.aggregator.processing.AggregationResult;
import org.unibl.etf.invoice.aggregator.processing.InvoiceAggregationException;
import org.unibl.etf.invoice.aggregator.processing.InvoiceEventReducer;
import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonException;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;

public class RedisAggregatedInvoiceRepository implements AggregatedInvoiceRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisAggregatedInvoiceRepository.class);
    private static final String PROCESSED_EVENT_VALUE = "1";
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
    private final String eventKeyPrefix;
    private final String clientKeyPrefix;
    private final String allIndexName;
    private final String statusIndexPrefix;
    private final int transactionMaxRetries;
    private final int shutdownTimeoutMs;
    private final boolean passwordPresent;
    private final AggregatedInvoiceRecordJsonCodec codec;
    private final InvoiceEventReducer reducer;
    private final JedisPool jedisPool;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public RedisAggregatedInvoiceRepository(
            AggregatorConfig config,
            AggregatedInvoiceRecordJsonCodec codec,
            InvoiceEventReducer reducer) {
        Objects.requireNonNull(config, "config must not be null");
        this.redisHost = requireNotBlank(config.getRedisHost(), "redisHost");
        this.redisPort = requirePort(config.getRedisPort(), "redisPort");
        this.redisDatabase = requireZeroOrPositive(config.getRedisDatabase(), "redisDatabase");
        this.redisPoolMaxTotal = requirePositive(config.getRedisPoolMaxTotal(), "redisPoolMaxTotal");
        this.redisPoolMaxIdle = requireZeroOrPositive(config.getRedisPoolMaxIdle(), "redisPoolMaxIdle");
        if (redisPoolMaxIdle > redisPoolMaxTotal) {
            throw new IllegalArgumentException("redisPoolMaxIdle must be less than or equal to redisPoolMaxTotal");
        }
        this.redisPoolMinIdle = requireZeroOrPositive(config.getRedisPoolMinIdle(), "redisPoolMinIdle");
        if (redisPoolMinIdle > redisPoolMaxIdle) {
            throw new IllegalArgumentException("redisPoolMinIdle must be less than or equal to redisPoolMaxIdle");
        }
        requirePositive(config.getRedisConnectTimeoutMs(), "redisConnectTimeoutMs");
        requirePositive(config.getRedisSocketTimeoutMs(), "redisSocketTimeoutMs");
        this.invoiceKeyPrefix = requireNotBlank(config.getRedisKeyInvoicePrefix(), "invoiceKeyPrefix");
        this.eventKeyPrefix = requireNotBlank(config.getRedisKeyEventPrefix(), "eventKeyPrefix");
        this.clientKeyPrefix = requireNotBlank(config.getRedisKeyClientPrefix(), "clientKeyPrefix");
        this.allIndexName = requireNotBlank(config.getRedisIndexAll(), "allIndexName");
        this.statusIndexPrefix = requireNotBlank(config.getRedisIndexStatusPrefix(), "statusIndexPrefix");
        this.transactionMaxRetries = requireRange(config.getRedisTransactionMaxRetries(), "transactionMaxRetries", 1, 1000);
        this.shutdownTimeoutMs = requirePositive(config.getRedisShutdownTimeoutMs(), "shutdownTimeoutMs");
        Optional<String> redisPassword = Objects.requireNonNull(
                config.getRedisPassword(),
                "redisPassword must not be null");
        this.passwordPresent = redisPassword.isPresent();
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.reducer = Objects.requireNonNull(reducer, "reducer must not be null");
        this.jedisPool = createPool(
                redisHost,
                redisPort,
                redisDatabase,
                redisPassword,
                config.getRedisConnectTimeoutMs(),
                config.getRedisSocketTimeoutMs(),
                redisPoolMaxTotal,
                redisPoolMaxIdle,
                redisPoolMinIdle);

        LOGGER.info(
                "Redis aggregation repository initialized host={} port={} database={} poolMaxTotal={} poolMaxIdle={} poolMinIdle={} transactionMaxRetries={}",
                redisHost,
                redisPort,
                redisDatabase,
                redisPoolMaxTotal,
                redisPoolMaxIdle,
                redisPoolMinIdle,
                transactionMaxRetries);
    }

    @Override
    public AggregationResult apply(InvoiceEvent event) throws AggregatedInvoiceRepositoryException {
        EventKeys keys = keysFor(event);
        ensureOpen("apply", keys.invoiceId());

        for (int attempt = 1; attempt <= transactionMaxRetries; attempt++) {
            LOGGER.debug("Redis aggregation attempt invoiceId={} messageId={} attempt={}",
                    keys.invoiceId(),
                    keys.messageId(),
                    attempt);
            try (Jedis jedis = jedisPool.getResource()) {
                watchKeys(jedis, keys);
                if (jedis.exists(keys.eventMarkerKey())) {
                    jedis.unwatch();
                    LOGGER.info("Duplicate aggregation event ignored invoiceId={} messageId={}",
                            keys.invoiceId(),
                            keys.messageId());
                    return new AggregationResult(AggregationOutcome.DUPLICATE, null, null);
                }

                AggregatedInvoiceRecord current = readCurrentRecord(jedis, keys);
                AggregationResult result = reduce(current, event, keys);
                ClientSummaryUpdate clientSummaryUpdate = clientSummaryUpdate(jedis, keys, result);
                Transaction transaction = jedis.multi();
                enqueueTransaction(transaction, keys, result);
                enqueueClientSummary(transaction, clientSummaryUpdate);
                List<Object> committed = transaction.exec();
                if (committed != null) {
                    logCommittedResult(keys, result);
                    logClientSummaryUpdate(keys, clientSummaryUpdate);
                    return result;
                }

                LOGGER.warn("Redis aggregation transaction conflict retry invoiceId={} messageId={} attempt={}",
                        keys.invoiceId(),
                        keys.messageId(),
                        attempt);
                LOGGER.debug("Redis aggregation transaction retry invoiceId={} messageId={} attempt={}",
                        keys.invoiceId(),
                        keys.messageId(),
                        attempt);
            } catch (JedisException e) {
                LOGGER.error("Redis infrastructure failure operation=apply invoiceId={} messageId={}",
                        keys.invoiceId(),
                        keys.messageId(),
                        e);
                throw operationFailure("apply", keys.invoiceId(), e);
            }
        }

        LOGGER.error("Redis aggregation transaction retry exhausted invoiceId={} messageId={}",
                keys.invoiceId(),
                keys.messageId());
        throw new AggregatedInvoiceRepositoryException(
                "Redis aggregation transaction retry exhausted invoiceId=" + keys.invoiceId());
    }

    @Override
    public Optional<AggregatedInvoiceRecord> findById(String invoiceId) throws AggregatedInvoiceRepositoryException {
        String normalizedInvoiceId = normalizeRequired(invoiceId, "invoiceId");
        ensureOpen("findById", normalizedInvoiceId);
        String recordKey = invoiceKey(normalizedInvoiceId);

        try (Jedis jedis = jedisPool.getResource()) {
            String json = jedis.get(recordKey);
            if (json == null) {
                return Optional.empty();
            }
            return Optional.of(deserialize(json, normalizedInvoiceId));
        } catch (JedisException e) {
            LOGGER.error("Redis infrastructure failure operation=findById invoiceId={}", normalizedInvoiceId, e);
            throw operationFailure("findById", normalizedInvoiceId, e);
        }
    }

    @Override
    public Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib)
            throws AggregatedInvoiceRepositoryException {
        String normalizedJib = normalizeRequired(jib, "jib");
        ensureOpen("findClientSummaryByJib", normalizedJib);
        String clientSummaryKey = clientKey(normalizedJib);

        try (Jedis jedis = jedisPool.getResource()) {
            ClientSummaryValue value = readClientSummary(jedis, clientSummaryKey);
            if (value == null) {
                return Optional.empty();
            }
            return Optional.of(new ClientInvoiceSummary(
                    normalizedJib,
                    value.totalBam(),
                    value.count(),
                    value.lastInvoiceId(),
                    value.lastUpdated()));
        } catch (JedisException e) {
            LOGGER.error("Redis infrastructure failure operation=findClientSummaryByJib", e);
            throw new AggregatedInvoiceRepositoryException(
                    "Redis aggregation operation failed operation=findClientSummaryByJib",
                    e);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        jedisPool.close();
        LOGGER.info("Redis aggregation repository closed shutdownTimeoutMs={}", shutdownTimeoutMs);
    }

    @Override
    public String toString() {
        return "RedisAggregatedInvoiceRepository{"
                + "redisHost='" + redisHost + '\''
                + ", redisPort=" + redisPort
                + ", redisDatabase=" + redisDatabase
                + ", redisPoolMaxTotal=" + redisPoolMaxTotal
                + ", redisPoolMaxIdle=" + redisPoolMaxIdle
                + ", redisPoolMinIdle=" + redisPoolMinIdle
                + ", invoiceKeyPrefix='" + invoiceKeyPrefix + '\''
                + ", eventKeyPrefix='" + eventKeyPrefix + '\''
                + ", clientKeyPrefix='" + clientKeyPrefix + '\''
                + ", allIndexName='" + allIndexName + '\''
                + ", statusIndexPrefix='" + statusIndexPrefix + '\''
                + ", transactionMaxRetries=" + transactionMaxRetries
                + ", shutdownTimeoutMs=" + shutdownTimeoutMs
                + ", passwordPresent=" + passwordPresent
                + '}';
    }

    private AggregatedInvoiceRecord readCurrentRecord(Jedis jedis, EventKeys keys)
            throws AggregatedInvoiceRepositoryException {
        String json = jedis.get(keys.recordKey());
        if (json == null) {
            return null;
        }
        return deserialize(json, keys.invoiceId());
    }

    private void watchKeys(Jedis jedis, EventKeys keys) {
        Optional<String> clientSummaryKey = keys.clientSummaryKey();
        if (clientSummaryKey.isPresent()) {
            jedis.watch(keys.recordKey(), keys.eventMarkerKey(), clientSummaryKey.get());
        } else {
            jedis.watch(keys.recordKey(), keys.eventMarkerKey());
        }
    }

    private AggregationResult reduce(
            AggregatedInvoiceRecord current,
            InvoiceEvent event,
            EventKeys keys) throws AggregatedInvoiceRepositoryException {
        try {
            return reducer.reduce(current, event);
        } catch (InvoiceAggregationException e) {
            LOGGER.warn("Malformed or incompatible aggregation event rejected invoiceId={} messageId={}",
                    keys.invoiceId(),
                    keys.messageId());
            throw new AggregatedInvoiceRepositoryException(
                    "Aggregation event rejected invoiceId=" + keys.invoiceId(),
                    e,
                    !e.isInvalidIncomingEvent());
        }
    }

    private void enqueueTransaction(Transaction transaction, EventKeys keys, AggregationResult result)
            throws AggregatedInvoiceRepositoryException {
        AggregationOutcome outcome = result.getOutcome();
        if (outcome == AggregationOutcome.CREATED || outcome == AggregationOutcome.UPDATED) {
            AggregatedInvoiceRecord current = result.getCurrentRecord();
            if (current == null) {
                throw new AggregatedInvoiceRepositoryException("Aggregation result missing current record");
            }
            String json = serialize(current, keys.invoiceId());
            double score = scoreFrom(current.getLastEventTimestamp(), keys.invoiceId());
            transaction.set(keys.recordKey(), json);
            transaction.zadd(allIndexName, score, keys.invoiceId());
            AggregatedInvoiceRecord previous = result.getPreviousRecord();
            if (previous != null && previous.getStatus() != null && previous.getStatus() != current.getStatus()) {
                transaction.zrem(statusIndex(previous.getStatus()), keys.invoiceId());
            }
            transaction.zadd(statusIndex(current.getStatus()), score, keys.invoiceId());
            LOGGER.debug("Redis aggregation index update invoiceId={} status={} score={}",
                    keys.invoiceId(),
                    current.getStatus(),
                    (long) score);
        }
        transaction.set(keys.eventMarkerKey(), PROCESSED_EVENT_VALUE);
    }

    private ClientSummaryUpdate clientSummaryUpdate(
            Jedis jedis,
            EventKeys keys,
            AggregationResult result) throws AggregatedInvoiceRepositoryException {
        if (!shouldUpdateClientSummary(result)) {
            return null;
        }
        String clientSummaryKey = keys.clientSummaryKey()
                .orElseThrow(() -> new AggregatedInvoiceRepositoryException(
                        "Approved aggregation result missing client summary key invoiceId=" + keys.invoiceId()));
        AggregatedInvoiceRecord current = result.getCurrentRecord();
        Invoice invoice = current.getInvoice();
        Client client = invoice.getClient();
        normalizeRequired(client.getJib(), "clientJib");
        ClientSummaryValue previous = readClientSummary(jedis, clientSummaryKey);
        if (previous == null) {
            previous = new ClientSummaryValue(BigDecimal.ZERO, 0L, null, null);
        }

        BigDecimal newTotal = previous.totalBam().add(invoice.getTotalBam());
        long newCount;
        try {
            newCount = Math.addExact(previous.count(), 1L);
        } catch (ArithmeticException e) {
            throw new AggregatedInvoiceRepositoryException(
                    "Client invoice summary count overflow invoiceId=" + keys.invoiceId(),
                    e);
        }
        LOGGER.debug(
                "Redis client summary update calculated invoiceId={} previousTotalBAM={} newTotalBAM={} previousCount={} newCount={}",
                keys.invoiceId(),
                previous.totalBam().toPlainString(),
                newTotal.toPlainString(),
                previous.count(),
                newCount);
        return new ClientSummaryUpdate(
                clientSummaryKey,
                new ClientSummaryValue(newTotal, newCount, current.getInvoiceId(), current.getUpdatedAt()));
    }

    private void enqueueClientSummary(Transaction transaction, ClientSummaryUpdate update) {
        if (update == null) {
            return;
        }
        ClientSummaryValue value = update.value();
        transaction.hset(update.key(), Map.of(
                CLIENT_FIELD_TOTAL_BAM, value.totalBam().toPlainString(),
                CLIENT_FIELD_COUNT, Long.toString(value.count()),
                CLIENT_FIELD_LAST_INVOICE_ID, value.lastInvoiceId(),
                CLIENT_FIELD_LAST_UPDATED, value.lastUpdated()));
    }

    private ClientSummaryValue readClientSummary(Jedis jedis, String clientSummaryKey)
            throws AggregatedInvoiceRepositoryException {
        Map<String, String> fields = jedis.hgetAll(clientSummaryKey);
        if (fields == null || fields.isEmpty()) {
            return null;
        }
        if (fields.size() != 4
                || !fields.containsKey(CLIENT_FIELD_TOTAL_BAM)
                || !fields.containsKey(CLIENT_FIELD_COUNT)
                || !fields.containsKey(CLIENT_FIELD_LAST_INVOICE_ID)
                || !fields.containsKey(CLIENT_FIELD_LAST_UPDATED)) {
            LOGGER.error("Corrupt client summary in Redis reason=incomplete-or-extra-fields");
            throw new AggregatedInvoiceRepositoryException("Corrupt client summary hash");
        }
        try {
            BigDecimal totalBam = new BigDecimal(fields.get(CLIENT_FIELD_TOTAL_BAM));
            if (totalBam.compareTo(BigDecimal.ZERO) < 0) {
                throw new NumberFormatException("negative totalBAM");
            }
            long count = Long.parseLong(fields.get(CLIENT_FIELD_COUNT));
            if (count < 0) {
                throw new NumberFormatException("negative count");
            }
            String lastInvoiceId = normalizeRequired(fields.get(CLIENT_FIELD_LAST_INVOICE_ID), "lastInvoiceId");
            String lastUpdated = normalizeRequired(fields.get(CLIENT_FIELD_LAST_UPDATED), "lastUpdated");
            return new ClientSummaryValue(totalBam, count, lastInvoiceId, lastUpdated);
        } catch (NumberFormatException e) {
            LOGGER.error("Corrupt client summary in Redis reason=malformed-number", e);
            throw new AggregatedInvoiceRepositoryException("Corrupt client summary hash", e);
        }
    }

    private void logClientSummaryUpdate(EventKeys keys, ClientSummaryUpdate update) {
        if (update == null) {
            return;
        }
        LOGGER.info("Redis approved client summary updated invoiceId={} totalBAM={} count={}",
                keys.invoiceId(),
                update.value().totalBam().toPlainString(),
                update.value().count());
    }

    private void logCommittedResult(EventKeys keys, AggregationResult result) {
        switch (result.getOutcome()) {
            case CREATED -> LOGGER.info("Invoice aggregation record created invoiceId={} messageId={}",
                    keys.invoiceId(),
                    keys.messageId());
            case UPDATED -> LOGGER.info("Invoice aggregation state updated invoiceId={} messageId={}",
                    keys.invoiceId(),
                    keys.messageId());
            case STALE -> LOGGER.warn("Stale aggregation event ignored invoiceId={} messageId={}",
                    keys.invoiceId(),
                    keys.messageId());
            case NO_CHANGE -> LOGGER.info("Aggregation event made no state change invoiceId={} messageId={}",
                    keys.invoiceId(),
                    keys.messageId());
            case DUPLICATE -> LOGGER.info("Duplicate aggregation event ignored invoiceId={} messageId={}",
                    keys.invoiceId(),
                    keys.messageId());
        }
        AggregatedInvoiceRecord previous = result.getPreviousRecord();
        AggregatedInvoiceRecord current = result.getCurrentRecord();
        LOGGER.debug("Redis aggregation version change invoiceId={} previousVersion={} currentVersion={}",
                keys.invoiceId(),
                previous == null ? null : previous.getVersion(),
                current == null ? null : current.getVersion());
    }

    private String serialize(AggregatedInvoiceRecord record, String invoiceId)
            throws AggregatedInvoiceRepositoryException {
        try {
            return new String(codec.serialize(record), StandardCharsets.UTF_8);
        } catch (AggregatedInvoiceRecordJsonException e) {
            throw new AggregatedInvoiceRepositoryException(
                    "Could not serialize aggregation record invoiceId=" + invoiceId,
                    e);
        }
    }

    private AggregatedInvoiceRecord deserialize(String json, String invoiceId)
            throws AggregatedInvoiceRepositoryException {
        try {
            return codec.deserialize(json.getBytes(StandardCharsets.UTF_8));
        } catch (AggregatedInvoiceRecordJsonException e) {
            LOGGER.error("Corrupt aggregated invoice record in Redis invoiceId={}", invoiceId, e);
            throw new AggregatedInvoiceRepositoryException(
                    "Corrupt aggregated invoice record invoiceId=" + invoiceId,
                    e);
        }
    }

    private EventKeys keysFor(InvoiceEvent event) throws AggregatedInvoiceRepositoryException {
        if (event == null) {
            throw new AggregatedInvoiceRepositoryException("event must not be null");
        }
        String messageId = normalizeRequired(event.getMessageId(), "messageId");
        if (event.getInvoice() == null) {
            throw new AggregatedInvoiceRepositoryException("event invoice must not be null");
        }
        String invoiceId = normalizeRequired(event.getInvoice().getId(), "invoiceId");
        Optional<String> clientSummaryKey = clientSummaryKeyForApproved(event, invoiceId);
        return new EventKeys(messageId, invoiceId, invoiceKey(invoiceId), eventMarkerKey(messageId), clientSummaryKey);
    }

    private Optional<String> clientSummaryKeyForApproved(InvoiceEvent event, String invoiceId)
            throws AggregatedInvoiceRepositoryException {
        if (event.getStatus() != InvoiceStatus.APPROVED) {
            return Optional.empty();
        }
        Invoice invoice = event.getInvoice();
        Client client = invoice.getClient();
        if (client == null) {
            throw new AggregatedInvoiceRepositoryException(
                    "Approved event client must not be null invoiceId=" + invoiceId,
                    false);
        }
        normalizeRequired(client.getName(), "clientName");
        String clientJib = normalizeRequired(client.getJib(), "clientJib");
        BigDecimal totalBam = invoice.getTotalBam();
        if (totalBam == null || totalBam.compareTo(BigDecimal.ZERO) <= 0) {
            throw new AggregatedInvoiceRepositoryException(
                    "Approved event totalBAM must be positive invoiceId=" + invoiceId,
                    false);
        }
        return Optional.of(clientKey(clientJib));
    }

    private String invoiceKey(String invoiceId) {
        return invoiceKeyPrefix + invoiceId;
    }

    private String eventMarkerKey(String messageId) {
        return eventKeyPrefix + messageId;
    }

    private String clientKey(String clientJib) {
        return clientKeyPrefix + clientJib;
    }

    private String statusIndex(InvoiceStatus status) {
        return statusIndexPrefix + status.name();
    }

    private static double scoreFrom(String timestamp, String invoiceId) throws AggregatedInvoiceRepositoryException {
        try {
            return Instant.parse(timestamp).toEpochMilli();
        } catch (DateTimeParseException e) {
            throw new AggregatedInvoiceRepositoryException(
                    "Could not calculate aggregation index score invoiceId=" + invoiceId,
                    e);
        }
    }

    private void ensureOpen(String operation, String invoiceId) throws AggregatedInvoiceRepositoryException {
        if (closed.get()) {
            throw new AggregatedInvoiceRepositoryException("Redis aggregation repository is closed operation="
                    + operation
                    + " invoiceId="
                    + invoiceId);
        }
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

    private static AggregatedInvoiceRepositoryException operationFailure(
            String operation,
            String invoiceId,
            JedisException cause) {
        return new AggregatedInvoiceRepositoryException(
                "Redis aggregation operation failed operation=" + operation + " invoiceId=" + invoiceId,
                cause);
    }

    private static String normalizeRequired(String value, String name) throws AggregatedInvoiceRepositoryException {
        if (value == null) {
            throw new AggregatedInvoiceRepositoryException(name + " must not be null");
        }
        String normalized = value.trim();
        if (normalized.isBlank()) {
            throw new AggregatedInvoiceRepositoryException(name + " must not be blank");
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

    private static int requireRange(int value, String name, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between " + minimum + " and " + maximum);
        }
        return value;
    }

    private static boolean shouldUpdateClientSummary(AggregationResult result) {
        AggregatedInvoiceRecord current = result.getCurrentRecord();
        if (current == null || current.getStatus() != InvoiceStatus.APPROVED) {
            return false;
        }
        return switch (result.getOutcome()) {
            case CREATED -> true;
            case UPDATED -> {
                AggregatedInvoiceRecord previous = result.getPreviousRecord();
                yield previous == null || previous.getStatus() != InvoiceStatus.APPROVED;
            }
            case DUPLICATE, STALE, NO_CHANGE -> false;
        };
    }

    private record ClientSummaryValue(
            BigDecimal totalBam,
            long count,
            String lastInvoiceId,
            String lastUpdated) {
    }

    private record ClientSummaryUpdate(String key, ClientSummaryValue value) {
    }

    private record EventKeys(
            String messageId,
            String invoiceId,
            String recordKey,
            String eventMarkerKey,
            Optional<String> clientSummaryKey) {
    }
}
