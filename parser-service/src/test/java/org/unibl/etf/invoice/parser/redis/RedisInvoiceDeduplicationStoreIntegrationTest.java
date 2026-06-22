package org.unibl.etf.invoice.parser.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import org.unibl.etf.invoice.parser.config.ParserConfig;

@EnabledIfSystemProperty(named = "redis.integration.tests", matches = "true")
class RedisInvoiceDeduplicationStoreIntegrationTest {
    private static final String REDIS_DEDUP_PREFIX_KEY = "redis.key.dedup.prefix";
    private static final long WAIT_SECONDS = 3L;

    private final Set<String> trackedInvoiceIds = ConcurrentHashMap.newKeySet();

    private String previousPrefix;
    private RedisInvoiceDeduplicationStore store;

    @BeforeEach
    void createStore() {
        previousPrefix = System.getProperty(REDIS_DEDUP_PREFIX_KEY);
        System.setProperty(REDIS_DEDUP_PREFIX_KEY, "invoice:dedup:test:" + UUID.randomUUID() + ":");
        store = new RedisInvoiceDeduplicationStore(new ParserConfig());
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            cleanupTrackedKeys();
        } finally {
            if (store != null) {
                store.close();
            }
            restoreSystemProperty(REDIS_DEDUP_PREFIX_KEY, previousPrefix);
        }
    }

    @Test
    void firstRegistrationSucceedsSecondRegistrationIsDuplicateAndRemoveAllowsRetry() throws Exception {
        String invoiceId = track("INV-" + UUID.randomUUID());

        assertTrue(store.tryRegister(invoiceId));
        assertFalse(store.tryRegister(invoiceId));

        store.remove(invoiceId);
        assertTrue(store.tryRegister(invoiceId));
        store.remove("missing-" + UUID.randomUUID());
    }

    @Test
    void surroundingWhitespaceMapsToTheSameInvoiceId() throws Exception {
        String invoiceId = track("WHITESPACE-" + UUID.randomUUID());

        assertTrue(store.tryRegister("  " + invoiceId + "  "));
        assertFalse(store.tryRegister(invoiceId));
    }

    @Test
    void concurrentRegistrationsForSameInvoiceIdHaveExactlyOneWinner() throws Exception {
        String invoiceId = track("CONCURRENT-" + UUID.randomUUID());
        int attempts = 8;
        ExecutorService executor = Executors.newFixedThreadPool(attempts);
        CountDownLatch ready = new CountDownLatch(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < attempts; i++) {
                futures.add(executor.submit(registrationCall(invoiceId, ready, start)));
            }

            assertTrue(ready.await(WAIT_SECONDS, TimeUnit.SECONDS));
            start.countDown();

            int successes = 0;
            int duplicates = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    successes++;
                } else {
                    duplicates++;
                }
            }

            assertEquals(1, successes);
            assertEquals(attempts - 1, duplicates);
        } finally {
            start.countDown();
            cancelUnfinished(futures);
            shutdownExecutor(executor);
        }
    }

    @Test
    void severalDifferentInvoiceIdsRegisterSuccessfully() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertTrue(store.tryRegister(track("MANY-" + i + "-" + UUID.randomUUID())));
        }
    }

    @Test
    void storeWorksAfterMultipleSequentialOperations() throws Exception {
        for (int i = 0; i < 5; i++) {
            String invoiceId = track("SEQUENTIAL-" + i + "-" + UUID.randomUUID());
            assertTrue(store.tryRegister(invoiceId));
            assertFalse(store.tryRegister(invoiceId));
            store.remove(invoiceId);
            assertTrue(store.tryRegister(invoiceId));
        }
    }

    @Test
    void cleanupRemovesEveryExactTestKey() throws Exception {
        String first = track("CLEANUP-A-" + UUID.randomUUID());
        String second = track("CLEANUP-B-" + UUID.randomUUID());
        assertTrue(store.tryRegister(first));
        assertTrue(store.tryRegister(second));

        cleanupTrackedKeys();

        assertTrue(store.tryRegister(track(first)));
        assertTrue(store.tryRegister(track(second)));
    }

    private Callable<Boolean> registrationCall(String invoiceId, CountDownLatch ready, CountDownLatch start) {
        return () -> {
            ready.countDown();
            assertTrue(start.await(WAIT_SECONDS, TimeUnit.SECONDS));
            return store.tryRegister(invoiceId);
        };
    }

    private String track(String invoiceId) {
        trackedInvoiceIds.add(invoiceId.trim());
        return invoiceId;
    }

    private void cleanupTrackedKeys() throws InvoiceDeduplicationException {
        for (String invoiceId : new ArrayList<>(trackedInvoiceIds)) {
            store.remove(invoiceId);
        }
        trackedInvoiceIds.clear();
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static void cancelUnfinished(List<Future<Boolean>> futures) {
        for (Future<Boolean> future : futures) {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static void shutdownExecutor(ExecutorService executor) throws InterruptedException {
        executor.shutdownNow();
        try {
            assertTrue(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }
}
