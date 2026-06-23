package org.unibl.etf.invoice.aggregator.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

import org.unibl.etf.invoice.aggregator.config.AggregatorConfig;
import org.unibl.etf.invoice.aggregator.processing.AggregationOutcome;
import org.unibl.etf.invoice.aggregator.processing.AggregationResult;
import org.unibl.etf.invoice.aggregator.processing.InvoiceEventReducer;
import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

@EnabledIfSystemProperty(named = "redis.integration.tests", matches = "true")
class RedisAggregatedInvoiceRepositoryIntegrationTest {
    private static final long WAIT_SECONDS = 5L;
    private static final List<String> OVERRIDDEN_KEYS = List.of(
            "redis.key.invoice.prefix",
            "redis.key.event.prefix",
            "redis.key.client.prefix",
            "redis.index.all",
            "redis.index.status.prefix",
            "redis.transaction.max.retries");

    private final Set<String> trackedInvoiceIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> trackedMessageIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> trackedClientJibs = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<String, String> previousProperties = new java.util.HashMap<>();

    private String invoicePrefix;
    private String eventPrefix;
    private String clientPrefix;
    private String allIndex;
    private String statusIndexPrefix;
    private AggregatorConfig config;
    private RedisAggregatedInvoiceRepository repository;
    private JedisPool cleanupPool;

    @BeforeEach
    void createRepository() {
        for (String key : OVERRIDDEN_KEYS) {
            previousProperties.put(key, System.getProperty(key));
        }
        String testId = UUID.randomUUID().toString();
        invoicePrefix = "invoice:test:" + testId + ":";
        eventPrefix = "invoice:event:test:" + testId + ":";
        clientPrefix = "client:test:" + testId + ":";
        allIndex = "invoices:test:" + testId;
        statusIndexPrefix = "invoices:status:test:" + testId + ":";
        System.setProperty("redis.key.invoice.prefix", invoicePrefix);
        System.setProperty("redis.key.event.prefix", eventPrefix);
        System.setProperty("redis.key.client.prefix", clientPrefix);
        System.setProperty("redis.index.all", allIndex);
        System.setProperty("redis.index.status.prefix", statusIndexPrefix);
        System.setProperty("redis.transaction.max.retries", "50");

        config = new AggregatorConfig();
        repository = new RedisAggregatedInvoiceRepository(
                config,
                new AggregatedInvoiceRecordJsonCodec(),
                new InvoiceEventReducer(Clock.fixed(Instant.parse("2026-06-22T12:30:00Z"), ZoneOffset.UTC)));
        cleanupPool = cleanupPool(config);
    }

    @AfterEach
    void cleanup() {
        try {
            cleanupExactKeys();
        } finally {
            if (repository != null) {
                repository.close();
            }
            if (cleanupPool != null) {
                cleanupPool.close();
            }
            for (String key : OVERRIDDEN_KEYS) {
                restoreSystemProperty(key, previousProperties.get(key));
            }
        }
    }

    @Test
    void firstEventCreatesRecordAndFindByIdReturnsCompleteRecord() throws Exception {
        InvoiceEvent event = track(event("INV-" + UUID.randomUUID(), InvoiceStatus.VALIDATED, "msg-create",
                "2026-06-22T12:00:00Z"));

        AggregationResult result = repository.apply(event);

        assertEquals(AggregationOutcome.CREATED, result.getOutcome());
        AggregatedInvoiceRecord found = repository.findById(event.getInvoice().getId()).orElseThrow();
        assertEquals(event.getInvoice().getId(), found.getInvoiceId());
        assertEquals(InvoiceStatus.VALIDATED, found.getStatus());
        assertEquals(1L, found.getVersion());
        assertEquals(event.getInvoice(), found.getInvoice());
    }

    @Test
    void validLifecycleEventUpdatesVersionAndStatusIndexMoves() throws Exception {
        String invoiceId = "INV-" + UUID.randomUUID();
        repository.apply(track(event(invoiceId, InvoiceStatus.VALIDATED, "msg-1", "2026-06-22T12:00:00Z")));

        AggregationResult result = repository.apply(
                track(event(invoiceId, InvoiceStatus.ENRICHED, "msg-2", "2026-06-22T12:10:00Z")));

        assertEquals(AggregationOutcome.UPDATED, result.getOutcome());
        assertEquals(2L, repository.findById(invoiceId).orElseThrow().getVersion());
        try (Jedis jedis = cleanupPool.getResource()) {
            assertNotNull(jedis.zscore(allIndex, invoiceId));
            assertEquals(null, jedis.zscore(statusIndexPrefix + InvoiceStatus.VALIDATED.name(), invoiceId));
            assertNotNull(jedis.zscore(statusIndexPrefix + InvoiceStatus.ENRICHED.name(), invoiceId));
        }
    }

    @Test
    void exactDuplicateMessageReturnsDuplicate() throws Exception {
        InvoiceEvent event = track(event("INV-" + UUID.randomUUID(), InvoiceStatus.VALIDATED, "msg-dup",
                "2026-06-22T12:00:00Z"));

        assertEquals(AggregationOutcome.CREATED, repository.apply(event).getOutcome());
        assertEquals(AggregationOutcome.DUPLICATE, repository.apply(event).getOutcome());
    }

    @Test
    void staleEventIsMarkedAndRepeatedStaleDeliveryIsDuplicate() throws Exception {
        String invoiceId = "INV-" + UUID.randomUUID();
        repository.apply(track(event(invoiceId, InvoiceStatus.ENRICHED, "msg-enriched", "2026-06-22T12:10:00Z")));
        InvoiceEvent stale = track(event(invoiceId, InvoiceStatus.VALIDATED, "msg-stale", "2026-06-22T12:15:00Z"));

        assertEquals(AggregationOutcome.STALE, repository.apply(stale).getOutcome());
        assertEquals(AggregationOutcome.DUPLICATE, repository.apply(stale).getOutcome());
        assertEquals(InvoiceStatus.ENRICHED, repository.findById(invoiceId).orElseThrow().getStatus());
    }

    @Test
    void terminalStateCannotRegress() throws Exception {
        String invoiceId = "INV-" + UUID.randomUUID();
        repository.apply(track(event(invoiceId, InvoiceStatus.APPROVED, "msg-approved", "2026-06-22T12:10:00Z")));

        AggregationResult result = repository.apply(
                track(event(invoiceId, InvoiceStatus.REJECTED, "msg-rejected", "2026-06-22T12:15:00Z")));

        assertEquals(AggregationOutcome.STALE, result.getOutcome());
        assertEquals(InvoiceStatus.APPROVED, repository.findById(invoiceId).orElseThrow().getStatus());
    }

    @Test
    void firstApprovedEventCreatesClientSummaryAndDuplicateDoesNotIncrement() throws Exception {
        InvoiceEvent event = track(event("INV-" + UUID.randomUUID(), InvoiceStatus.APPROVED, "msg-approved",
                "2026-06-22T12:10:00Z", "jib-123", new BigDecimal("123.4500")));

        assertEquals(AggregationOutcome.CREATED, repository.apply(event).getOutcome());
        assertEquals(AggregationOutcome.DUPLICATE, repository.apply(event).getOutcome());

        ClientInvoiceSummary summary = repository.findClientSummaryByJib(" jib-123 ").orElseThrow();
        assertEquals("jib-123", summary.getClientJib());
        assertEquals(new BigDecimal("123.4500"), summary.getTotalBam());
        assertEquals(1L, summary.getCount());
        assertEquals(event.getInvoice().getId(), summary.getLastInvoiceId());
        assertEquals("2026-06-22T12:30:00Z", summary.getLastUpdated());
        try (Jedis jedis = cleanupPool.getResource()) {
            assertEquals(Set.of("totalBAM", "count", "lastInvoiceId", "lastUpdated"),
                    jedis.hkeys(clientPrefix + "jib-123"));
        }
    }

    @Test
    void nonApprovedAndRepeatedApprovedUpdatesDoNotCreateOrIncrementClientSummary() throws Exception {
        String invoiceId = "INV-" + UUID.randomUUID();
        repository.apply(track(event(invoiceId, InvoiceStatus.ENRICHED, "msg-enriched",
                "2026-06-22T12:00:00Z", "jib-123", new BigDecimal("123.4500"))));
        assertTrue(repository.findClientSummaryByJib("jib-123").isEmpty());

        repository.apply(track(event(invoiceId, InvoiceStatus.APPROVED, "msg-approved",
                "2026-06-22T12:10:00Z", "jib-123", new BigDecimal("123.4500"))));
        repository.apply(track(event(invoiceId, InvoiceStatus.APPROVED, "msg-approved-2",
                "2026-06-22T12:20:00Z", "jib-123", new BigDecimal("123.4500"))));

        ClientInvoiceSummary summary = repository.findClientSummaryByJib("jib-123").orElseThrow();
        assertEquals(new BigDecimal("123.4500"), summary.getTotalBam());
        assertEquals(1L, summary.getCount());
    }

    @Test
    void twoApprovedInvoicesForSameClientSumExactlyAndDifferentClientsAreIndependent() throws Exception {
        repository.apply(track(event("INV-" + UUID.randomUUID(), InvoiceStatus.APPROVED, "msg-a",
                "2026-06-22T12:10:00Z", "jib-same", new BigDecimal("0.1000"))));
        repository.apply(track(event("INV-" + UUID.randomUUID(), InvoiceStatus.APPROVED, "msg-b",
                "2026-06-22T12:11:00Z", "jib-same", new BigDecimal("0.2000"))));
        repository.apply(track(event("INV-" + UUID.randomUUID(), InvoiceStatus.APPROVED, "msg-c",
                "2026-06-22T12:12:00Z", "jib-other", new BigDecimal("5.00"))));

        ClientInvoiceSummary same = repository.findClientSummaryByJib("jib-same").orElseThrow();
        ClientInvoiceSummary other = repository.findClientSummaryByJib("jib-other").orElseThrow();

        assertEquals(new BigDecimal("0.3000"), same.getTotalBam());
        assertEquals(2L, same.getCount());
        assertEquals(new BigDecimal("5.00"), other.getTotalBam());
        assertEquals(1L, other.getCount());
    }

    @Test
    void concurrentApprovedInvoicesForSameClientDoNotLoseTotals() throws Exception {
        List<InvoiceEvent> approvals = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            approvals.add(track(event("INV-" + UUID.randomUUID(), InvoiceStatus.APPROVED, "msg-concurrent-" + i,
                    "2026-06-22T12:1" + i + ":00Z", "jib-concurrent", new BigDecimal("1.25"))));
        }
        java.util.concurrent.atomic.AtomicInteger index = new java.util.concurrent.atomic.AtomicInteger();

        runConcurrent(approvals.size(), index, current ->
                repository.apply(approvals.get(current)).getOutcome());

        ClientInvoiceSummary summary = repository.findClientSummaryByJib("jib-concurrent").orElseThrow();
        assertEquals(new BigDecimal("10.00"), summary.getTotalBam());
        assertEquals(8L, summary.getCount());
    }

    @Test
    void malformedClientSummaryProducesRepositoryException() throws Exception {
        String jib = trackClientJib("jib-corrupt");
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.hset(clientPrefix + jib, Map.of("totalBAM", "not-money", "count", "1",
                    "lastInvoiceId", "INV-1", "lastUpdated", "2026-06-22T12:00:00Z"));
        }

        assertThrows(AggregatedInvoiceRepositoryException.class, () -> repository.findClientSummaryByJib(jib));
    }

    @Test
    void severalInvoiceIdsRemainIndependent() throws Exception {
        List<String> ids = List.of("INV-" + UUID.randomUUID(), "INV-" + UUID.randomUUID(), "INV-" + UUID.randomUUID());

        for (int i = 0; i < ids.size(); i++) {
            repository.apply(track(event(ids.get(i), InvoiceStatus.VALIDATED, "msg-many-" + i,
                    "2026-06-22T12:0" + i + ":00Z")));
        }

        for (String id : ids) {
            assertEquals(id, repository.findById(id).orElseThrow().getInvoiceId());
        }
    }

    @Test
    void concurrentIdenticalEventApplicationHasOneCreateAndRestDuplicates() throws Exception {
        InvoiceEvent event = track(event("INV-" + UUID.randomUUID(), InvoiceStatus.VALIDATED, "msg-concurrent",
                "2026-06-22T12:00:00Z"));
        List<AggregationOutcome> outcomes = runConcurrent(8, () -> repository.apply(event).getOutcome());

        assertEquals(1, count(outcomes, AggregationOutcome.CREATED));
        assertEquals(7, count(outcomes, AggregationOutcome.DUPLICATE));
    }

    @Test
    void concurrentSequentialStateEventsDoNotProducePartialState() throws Exception {
        String invoiceId = "INV-" + UUID.randomUUID();
        repository.apply(track(event(invoiceId, InvoiceStatus.VALIDATED, "msg-start", "2026-06-22T12:00:00Z")));
        List<InvoiceEvent> events = List.of(
                track(event(invoiceId, InvoiceStatus.RETRY, "msg-retry", "2026-06-22T12:02:00Z")),
                track(event(invoiceId, InvoiceStatus.ENRICHED, "msg-enriched", "2026-06-22T12:04:00Z")),
                track(event(invoiceId, InvoiceStatus.ENRICHED, "msg-enriched-2", "2026-06-22T12:05:00Z")));

        runConcurrent(events.size(), new java.util.concurrent.atomic.AtomicInteger(0), index ->
                repository.apply(events.get(index)).getOutcome());

        AggregatedInvoiceRecord found = repository.findById(invoiceId).orElseThrow();
        assertTrue(EnumSet.of(InvoiceStatus.RETRY, InvoiceStatus.ENRICHED).contains(found.getStatus()));
        try (Jedis jedis = cleanupPool.getResource()) {
            assertNotNull(jedis.get(invoicePrefix + invoiceId));
            assertNotNull(jedis.zscore(allIndex, invoiceId));
        }
    }

    @Test
    void malformedStoredJsonProducesRepositoryException() throws Exception {
        String invoiceId = trackInvoiceId("INV-" + UUID.randomUUID());
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.set(invoicePrefix + invoiceId, "{bad json");
        }

        assertThrows(AggregatedInvoiceRepositoryException.class, () -> repository.findById(invoiceId));
    }

    @Test
    void closeBehaviorRejectsOperationsAfterClose() throws Exception {
        repository.close();

        assertThrows(AggregatedInvoiceRepositoryException.class, () -> repository.findById("INV-1"));
    }

    private InvoiceEvent track(InvoiceEvent event) {
        trackInvoiceId(event.getInvoice().getId());
        trackedMessageIds.add(event.getMessageId().trim());
        if (event.getInvoice().getClient() != null && event.getInvoice().getClient().getJib() != null) {
            trackClientJib(event.getInvoice().getClient().getJib());
        }
        return event;
    }

    private String trackInvoiceId(String invoiceId) {
        trackedInvoiceIds.add(invoiceId.trim());
        return invoiceId;
    }

    private String trackClientJib(String clientJib) {
        trackedClientJibs.add(clientJib.trim());
        return clientJib;
    }

    private void cleanupExactKeys() {
        try (Jedis jedis = cleanupPool.getResource()) {
            for (String invoiceId : new ArrayList<>(trackedInvoiceIds)) {
                jedis.del(invoicePrefix + invoiceId);
            }
            for (String messageId : new ArrayList<>(trackedMessageIds)) {
                jedis.del(eventPrefix + messageId);
            }
            for (String clientJib : new ArrayList<>(trackedClientJibs)) {
                jedis.del(clientPrefix + clientJib);
            }
            jedis.del(allIndex);
            for (InvoiceStatus status : InvoiceStatus.values()) {
                jedis.del(statusIndexPrefix + status.name());
            }
        }
        trackedInvoiceIds.clear();
        trackedMessageIds.clear();
        trackedClientJibs.clear();
    }

    private static List<AggregationOutcome> runConcurrent(int count, Callable<AggregationOutcome> task)
            throws Exception {
        java.util.concurrent.atomic.AtomicInteger ignored = new java.util.concurrent.atomic.AtomicInteger();
        return runConcurrent(count, ignored, index -> task.call());
    }

    private static List<AggregationOutcome> runConcurrent(
            int count,
            java.util.concurrent.atomic.AtomicInteger index,
            ThrowingIndexedTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<AggregationOutcome>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                futures.add(executor.submit(() -> {
                    int current = index.getAndIncrement();
                    ready.countDown();
                    assertTrue(ready.await(WAIT_SECONDS, TimeUnit.SECONDS));
                    assertTrue(start.await(WAIT_SECONDS, TimeUnit.SECONDS));
                    return task.call(current);
                }));
            }
            start.countDown();

            List<AggregationOutcome> outcomes = new ArrayList<>();
            for (Future<AggregationOutcome> future : futures) {
                outcomes.add(future.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    private static int count(List<AggregationOutcome> outcomes, AggregationOutcome expected) {
        int matches = 0;
        for (AggregationOutcome outcome : outcomes) {
            if (outcome == expected) {
                matches++;
            }
        }
        return matches;
    }

    private static JedisPool cleanupPool(AggregatorConfig config) {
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

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static InvoiceEvent event(String invoiceId, InvoiceStatus status, String messageId, String timestamp) {
        return new InvoiceEvent(
                messageId,
                timestamp,
                status,
                invoice(invoiceId, "jib-123", new BigDecimal("123.4500")),
                List.of("checked"),
                "processed",
                status == InvoiceStatus.RETRY ? 1 : 0);
    }

    private static InvoiceEvent event(
            String invoiceId,
            InvoiceStatus status,
            String messageId,
            String timestamp,
            String clientJib,
            BigDecimal totalBam) {
        return new InvoiceEvent(
                messageId,
                timestamp,
                status,
                invoice(invoiceId, clientJib, totalBam),
                List.of("checked"),
                "processed",
                status == InvoiceStatus.RETRY ? 1 : 0);
    }

    private static Invoice invoice(String invoiceId, String clientJib, BigDecimal totalBam) {
        return new Invoice(
                invoiceId,
                new Client("Acme International", clientJib, "billing@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                List.of(new InvoiceItem("Consulting service", new BigDecimal("2.500"), new BigDecimal("49.3800"))),
                totalBam,
                RateSource.API);
    }

    @FunctionalInterface
    private interface ThrowingIndexedTask {
        AggregationOutcome call(int index) throws Exception;
    }
}
