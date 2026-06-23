package org.unibl.etf.invoice.enrichment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;

class EnrichmentApplicationTest {
    @Test
    void runtimeStartsPublisherBeforeConsumersAndClosesInReverseOperationalOrder() throws Exception {
        List<String> calls = new ArrayList<>();
        RecordingResource publisher = new RecordingResource("publisher", calls);
        RecordingResource validated = new RecordingResource("validated", calls);
        RecordingResource retryReady = new RecordingResource("retry-ready", calls);
        RecordingCloseable rateCache = new RecordingCloseable("rate-cache", calls);
        CountDownLatch latch = new CountDownLatch(1);
        EnrichmentApplication.EnrichmentServiceRuntime runtime = new EnrichmentApplication.EnrichmentServiceRuntime(
                publisher,
                validated,
                retryReady,
                rateCache,
                latch);

        runtime.start();
        runtime.close();
        runtime.close();

        assertEquals(List.of(
                "start:publisher",
                "start:validated",
                "start:retry-ready",
                "close:retry-ready",
                "close:validated",
                "close:publisher",
                "close:rate-cache"), calls);
        assertEquals(0, latch.getCount());
    }

    @Test
    void partialStartupFailureClosesPreviouslyStartedResources() {
        List<String> calls = new ArrayList<>();
        RecordingResource publisher = new RecordingResource("publisher", calls);
        RecordingResource validated = new RecordingResource("validated", calls);
        validated.failOnStart = true;
        RecordingResource retryReady = new RecordingResource("retry-ready", calls);
        RecordingCloseable rateCache = new RecordingCloseable("rate-cache", calls);
        EnrichmentApplication.EnrichmentServiceRuntime runtime = new EnrichmentApplication.EnrichmentServiceRuntime(
                publisher,
                validated,
                retryReady,
                rateCache,
                new CountDownLatch(1));

        assertThrows(IllegalStateException.class, runtime::start);

        assertEquals(List.of(
                "start:publisher",
                "start:validated",
                "close:validated",
                "close:publisher",
                "close:rate-cache"), calls);
    }

    @Test
    void cleanupFailureDoesNotStopRemainingCleanup() throws Exception {
        List<String> calls = new ArrayList<>();
        RecordingResource publisher = new RecordingResource("publisher", calls);
        RecordingResource validated = new RecordingResource("validated", calls);
        validated.failOnClose = true;
        RecordingResource retryReady = new RecordingResource("retry-ready", calls);
        RecordingCloseable rateCache = new RecordingCloseable("rate-cache", calls);
        EnrichmentApplication.EnrichmentServiceRuntime runtime = new EnrichmentApplication.EnrichmentServiceRuntime(
                publisher,
                validated,
                retryReady,
                rateCache,
                new CountDownLatch(1));

        runtime.start();
        runtime.close();

        assertTrue(calls.contains("close:retry-ready"));
        assertTrue(calls.contains("close:validated"));
        assertTrue(calls.contains("close:publisher"));
        assertTrue(calls.contains("close:rate-cache"));
    }

    private static final class RecordingResource implements EnrichmentApplication.StartableResource {
        private final String name;
        private final List<String> calls;
        private boolean failOnStart;
        private boolean failOnClose;

        private RecordingResource(String name, List<String> calls) {
            this.name = name;
            this.calls = calls;
        }

        @Override
        public void start() {
            calls.add("start:" + name);
            if (failOnStart) {
                throw new IllegalStateException("start failed");
            }
        }

        @Override
        public void close() {
            calls.add("close:" + name);
            if (failOnClose) {
                throw new IllegalStateException("close failed");
            }
        }
    }

    private static final class RecordingCloseable implements AutoCloseable {
        private final String name;
        private final List<String> calls;

        private RecordingCloseable(String name, List<String> calls) {
            this.name = name;
            this.calls = calls;
        }

        @Override
        public void close() {
            calls.add("close:" + name);
        }
    }
}
