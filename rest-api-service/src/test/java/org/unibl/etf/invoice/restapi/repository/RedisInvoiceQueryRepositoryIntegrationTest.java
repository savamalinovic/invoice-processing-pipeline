package org.unibl.etf.invoice.restapi.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.restapi.config.RestApiConfig;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException.Category;

@EnabledIfSystemProperty(named = "redis.integration.tests", matches = "true")
class RedisInvoiceQueryRepositoryIntegrationTest {
    private final AggregatedInvoiceRecordJsonCodec codec = new AggregatedInvoiceRecordJsonCodec();
    private RestApiConfig config;
    private RedisInvoiceQueryRepository repository;
    private JedisPool cleanupPool;
    private String invoicePrefix;
    private String clientPrefix;
    private String allIndex;
    private String statusPrefix;
    private final List<String> exactKeysToDelete = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String testId = UUID.randomUUID().toString();
        invoicePrefix = "invoice:rest-test:" + testId + ":";
        clientPrefix = "client:rest-test:" + testId + ":";
        allIndex = "invoices:rest-test:" + testId;
        statusPrefix = "invoices:status:rest-test:" + testId + ":";
        exactKeysToDelete.add(allIndex);

        Properties properties = properties();
        config = RestApiConfig.forTesting(properties, name -> System.getenv(name));
        repository = new RedisInvoiceQueryRepository(config, codec);
        cleanupPool = cleanupPool(config);
    }

    @AfterEach
    void tearDown() {
        if (repository != null) {
            repository.close();
        }
        if (cleanupPool != null) {
            try (Jedis jedis = cleanupPool.getResource()) {
                for (String key : exactKeysToDelete) {
                    jedis.del(key);
                }
            }
            cleanupPool.close();
        }
    }

    @Test
    void readsInvoicesSummariesAndCounts() throws Exception {
        AggregatedInvoiceRecord older = record("INV-OLD", InvoiceStatus.APPROVED, new BigDecimal("10.00"));
        AggregatedInvoiceRecord newer = record("INV-NEW", InvoiceStatus.REJECTED, null);
        seedRecord(older, 1000.0);
        seedRecord(newer, 2000.0);
        seedSummary("1234567890123");

        assertEquals(List.of("INV-NEW", "INV-OLD"), repository.findAll().stream()
                .map(AggregatedInvoiceRecord::getInvoiceId)
                .toList());
        assertEquals(List.of("INV-OLD"), repository.findByStatus(InvoiceStatus.APPROVED).stream()
                .map(AggregatedInvoiceRecord::getInvoiceId)
                .toList());
        assertEquals("INV-OLD", repository.findById(" INV-OLD ").orElseThrow().getInvoiceId());
        assertTrue(repository.findById("MISSING").isEmpty());
        ClientInvoiceSummary summary = repository.findClientSummaryByJib("1234567890123").orElseThrow();
        assertEquals(new BigDecimal("10.00"), summary.getTotalBam());
        assertTrue(repository.findClientSummaryByJib("9999999999999").isEmpty());
        assertEquals(1L, repository.countByStatus(InvoiceStatus.REJECTED));
    }

    @Test
    void detectsCorruptRedisProjection() throws Exception {
        seedRecord(record("INV-1", InvoiceStatus.APPROVED, BigDecimal.TEN), 1000.0);

        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.set(invoicePrefix + "BROKEN", "{not-json");
            jedis.zadd(allIndex, 3000.0, "BROKEN");
            exactKeysToDelete.add(invoicePrefix + "BROKEN");
        }
        assertCategory(Category.CORRUPT_DATA, () -> repository.findAll());

        resetIndexesOnly();
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.zadd(allIndex, 3000.0, "MISSING");
        }
        assertCategory(Category.CORRUPT_DATA, () -> repository.findAll());

        resetIndexesOnly();
        seedRecord(record("INV-MISMATCH", InvoiceStatus.REJECTED, null), 4000.0);
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.zadd(statusPrefix + InvoiceStatus.APPROVED.name(), 4000.0, "INV-MISMATCH");
        }
        assertCategory(Category.CORRUPT_DATA, () -> repository.findByStatus(InvoiceStatus.APPROVED));
    }

    @Test
    void detectsMalformedClientSummaryHash() {
        exactKeysToDelete.add(clientPrefix + "1234567890123");
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.hset(clientPrefix + "1234567890123", Map.of(
                    "totalBAM", "not-a-number",
                    "count", "1",
                    "lastInvoiceId", "INV-1",
                    "lastUpdated", "2026-06-23T10:00:00Z"));
        }
        assertCategory(Category.CORRUPT_DATA, () -> repository.findClientSummaryByJib("1234567890123"));

        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.del(clientPrefix + "1234567890123");
            jedis.hset(clientPrefix + "1234567890123", Map.of("totalBAM", "10.00"));
        }
        assertCategory(Category.CORRUPT_DATA, () -> repository.findClientSummaryByJib("1234567890123"));
    }

    @Test
    void supportsConcurrentReadsAndClosedRepositoryFailsClearly() throws Exception {
        seedRecord(record("INV-1", InvoiceStatus.APPROVED, BigDecimal.TEN), 1000.0);

        List<CompletableFuture<List<AggregatedInvoiceRecord>>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return repository.findAll();
                } catch (InvoiceQueryRepositoryException e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        for (CompletableFuture<List<AggregatedInvoiceRecord>> future : futures) {
            assertEquals(1, future.get(3, TimeUnit.SECONDS).size());
        }

        repository.close();
        repository.close();
        assertCategory(Category.UNAVAILABLE, () -> repository.findAll());
    }

    private void seedRecord(AggregatedInvoiceRecord record, double score) throws Exception {
        String invoiceKey = invoicePrefix + record.getInvoiceId();
        String statusKey = statusPrefix + record.getStatus().name();
        exactKeysToDelete.add(invoiceKey);
        exactKeysToDelete.add(statusKey);
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.set(invoiceKey, new String(codec.serialize(record), StandardCharsets.UTF_8));
            jedis.zadd(allIndex, score, record.getInvoiceId());
            jedis.zadd(statusKey, score, record.getInvoiceId());
        }
    }

    private void seedSummary(String jib) {
        exactKeysToDelete.add(clientPrefix + jib);
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.hset(clientPrefix + jib, Map.of(
                    "totalBAM", "10.00",
                    "count", "1",
                    "lastInvoiceId", "INV-OLD",
                    "lastUpdated", "2026-06-23T10:00:00Z"));
        }
    }

    private void resetIndexesOnly() {
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.del(allIndex);
            for (InvoiceStatus status : InvoiceStatus.values()) {
                jedis.del(statusPrefix + status.name());
            }
        }
    }

    private static void assertCategory(Category category, ThrowingOperation operation) {
        InvoiceQueryRepositoryException exception = assertThrows(InvoiceQueryRepositoryException.class,
                operation::run);
        assertEquals(category, exception.getCategory());
    }

    private static AggregatedInvoiceRecord record(String id, InvoiceStatus status, BigDecimal totalBam) {
        Invoice invoice = new Invoice(
                id,
                new Client("Client", "1234567890123", "client@example.test"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(),
                totalBam,
                totalBam == null ? null : RateSource.API);
        return new AggregatedInvoiceRecord(
                id,
                invoice,
                status,
                List.of(),
                null,
                0,
                "message-" + id,
                "2026-06-23T10:00:00Z",
                "2026-06-23T10:00:01Z",
                1L);
    }

    private Properties properties() {
        Properties properties = new Properties();
        properties.setProperty("http.host", "127.0.0.1");
        properties.setProperty("http.port", "8080");
        properties.setProperty("http.base.path", "/api/");
        properties.setProperty("http.worker.threads", "4");
        properties.setProperty("http.shutdown.timeout.ms", "5000");
        properties.setProperty("redis.host", System.getProperty("redis.host", "127.0.0.1"));
        properties.setProperty("redis.port", System.getProperty("redis.port", "6379"));
        properties.setProperty("redis.database", System.getProperty("redis.database", "0"));
        properties.setProperty("redis.connect.timeout.ms", "2000");
        properties.setProperty("redis.socket.timeout.ms", "2000");
        properties.setProperty("redis.pool.max.total", "16");
        properties.setProperty("redis.pool.max.idle", "8");
        properties.setProperty("redis.pool.min.idle", "1");
        properties.setProperty("redis.key.invoice.prefix", invoicePrefix);
        properties.setProperty("redis.key.client.prefix", clientPrefix);
        properties.setProperty("redis.index.all", allIndex);
        properties.setProperty("redis.index.status.prefix", statusPrefix);
        properties.setProperty("stats.average.scale", "2");
        return properties;
    }

    private static JedisPool cleanupPool(RestApiConfig config) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(4);
        poolConfig.setMaxIdle(4);
        poolConfig.setMinIdle(0);
        DefaultJedisClientConfig.Builder builder = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(config.getRedisConnectTimeoutMs())
                .socketTimeoutMillis(config.getRedisSocketTimeoutMs())
                .database(config.getRedisDatabase());
        config.getRedisPassword().ifPresent(builder::password);
        return new JedisPool(poolConfig, new HostAndPort(config.getRedisHost(), config.getRedisPort()), builder.build());
    }

    private interface ThrowingOperation {
        void run() throws InvoiceQueryRepositoryException;
    }
}
