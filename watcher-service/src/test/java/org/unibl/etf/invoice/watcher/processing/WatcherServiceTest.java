package org.unibl.etf.invoice.watcher.processing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.watcher.tcp.ParserCommunicationException;

class WatcherServiceTest {
    private static final long WAIT_MS = 3_000L;
    private static final long RECONCILIATION_INTERVAL_MS = 50L;
    private static final long RETRY_DELAY_MS = 200L;
    private static final long STABILITY_INTERVAL_MS = 20L;
    private static final int STABILITY_REQUIRED_CHECKS = 2;
    private static final long STABILITY_MAX_WAIT_MS = 500L;
    private static final int MAX_XML_BYTES = 1024;

    @TempDir
    private Path tempDir;

    private Path inbox;
    private Path processed;
    private WatcherService service;

    @BeforeEach
    void setUpPaths() {
        inbox = tempDir.resolve("inbox");
        processed = tempDir.resolve("processed");
    }

    @AfterEach
    void closeService() {
        if (service != null) {
            service.close();
        }
    }

    @Test
    void startupCreatesMissingInboxAndProcessedDirectories() throws Exception {
        service = service(acceptedSender());

        service.start();

        assertTrue(Files.isDirectory(inbox));
        assertTrue(Files.isDirectory(processed));
    }

    @Test
    void existingXmlFileIsDiscoveredDuringInitialScan() throws Exception {
        Files.createDirectories(inbox);
        write(inbox.resolve("initial.xml"), "<invoice/>");
        RecordingSender sender = acceptedSender();
        service = service(sender);

        service.start();

        assertMoved("initial.xml");
        assertEquals("initial.xml", sender.take().filename());
    }

    @Test
    void newlyCreatedXmlFileIsDetected() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        write(inbox.resolve("created.xml"), "<invoice/>");

        assertMoved("created.xml");
        assertEquals("created.xml", sender.take().filename());
    }

    @Test
    void uppercaseXmlExtensionIsAccepted() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        write(inbox.resolve("upper.XML"), "<invoice/>");

        assertMoved("upper.XML");
        assertEquals("upper.XML", sender.take().filename());
    }

    @Test
    void nonXmlFilesAreIgnored() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        write(inbox.resolve("ignore.txt"), "not xml");

        assertNoSendWithin(sender, 250);
        assertTrue(Files.exists(inbox.resolve("ignore.txt")));
    }

    @Test
    void directoriesAreIgnored() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        Files.createDirectories(inbox.resolve("directory.xml"));

        assertNoSendWithin(sender, 250);
        assertTrue(Files.isDirectory(inbox.resolve("directory.xml")));
    }

    @Test
    void nestedXmlFilesAreIgnored() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        Files.createDirectories(inbox.resolve("nested"));
        write(inbox.resolve("nested").resolve("invoice.xml"), "<invoice/>");

        assertNoSendWithin(sender, 250);
        assertTrue(Files.exists(inbox.resolve("nested").resolve("invoice.xml")));
    }

    @Test
    void symbolicLinksAreIgnoredWhereSupported() throws Exception {
        Path target = tempDir.resolve("target.xml");
        write(target, "<invoice/>");
        Files.createDirectories(inbox);
        try {
            Files.createSymbolicLink(inbox.resolve("link.xml"), target);
        } catch (UnsupportedOperationException | IOException e) {
            return;
        }
        RecordingSender sender = acceptedSender();
        service = service(sender);

        service.start();

        assertNoSendWithin(sender, 250);
        assertTrue(Files.exists(inbox.resolve("link.xml")));
    }

    @Test
    void acceptedFileIsMovedToProcessed() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        write(inbox.resolve("accepted.xml"), "<invoice/>");

        assertMoved("accepted.xml");
        assertFalse(Files.exists(inbox.resolve("accepted.xml")));
    }

    @Test
    void movedContentIsIdenticalToOriginalContent() throws Exception {
        byte[] content = bytes("<invoice><id>INV-1</id></invoice>");
        service = startedService(acceptedSender());

        Files.write(inbox.resolve("content.xml"), content);

        assertMoved("content.xml");
        assertArrayEquals(content, Files.readAllBytes(processed.resolve("content.xml")));
    }

    @Test
    void sourceDisappearsAfterSuccessfulMove() throws Exception {
        service = startedService(acceptedSender());

        write(inbox.resolve("gone.xml"), "<invoice/>");

        assertMoved("gone.xml");
        assertFalse(Files.exists(inbox.resolve("gone.xml")));
    }

    @Test
    void rejectedFileRemainsInInbox() throws Exception {
        RecordingSender sender = new RecordingSender(record ->
                InvoiceAcknowledgment.rejected(record.filename(), "Invalid"));
        service = startedService(sender);

        write(inbox.resolve("rejected.xml"), "<invoice/>");

        sender.take();
        assertEventually(() -> Files.exists(inbox.resolve("rejected.xml")));
        assertFalse(Files.exists(processed.resolve("rejected.xml")));
    }

    @Test
    void communicationFailureLeavesFileInInbox() throws Exception {
        RecordingSender sender = new RecordingSender(record -> {
            throw new ParserCommunicationException("Parser unavailable");
        });
        service = startedService(sender);

        write(inbox.resolve("failure.xml"), "<invoice/>");

        sender.take();
        assertEventually(() -> Files.exists(inbox.resolve("failure.xml")));
        assertFalse(Files.exists(processed.resolve("failure.xml")));
    }

    @Test
    void failedFilesAreNotRetriedBeforeRetryDelay() throws Exception {
        RecordingSender sender = new RecordingSender(record ->
                InvoiceAcknowledgment.rejected(record.filename(), "Invalid"));
        service = service(sender, 1, 10, 40, 400, STABILITY_INTERVAL_MS, STABILITY_REQUIRED_CHECKS, STABILITY_MAX_WAIT_MS, MAX_XML_BYTES);
        service.start();

        write(inbox.resolve("retry-later.xml"), "<invoice/>");

        sender.take();
        assertNoSendWithin(sender, 180);
        assertEquals(1, sender.totalCount());
    }

    @Test
    void failedFilesAreRetriedAfterRetryDelay() throws Exception {
        RecordingSender sender = new RecordingSender(record ->
                InvoiceAcknowledgment.rejected(record.filename(), "Invalid"));
        service = service(sender, 1, 10, 40, 120, STABILITY_INTERVAL_MS, STABILITY_REQUIRED_CHECKS, STABILITY_MAX_WAIT_MS, MAX_XML_BYTES);
        service.start();

        write(inbox.resolve("retry.xml"), "<invoice/>");

        sender.take();
        assertEventually(() -> sender.totalCount() >= 2, 2_000);
    }

    @Test
    void duplicateCreateModifyEventsDoNotCauseConcurrentDuplicateSends() throws Exception {
        CountDownLatch firstSendStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstSend = new CountDownLatch(1);
        RecordingSender sender = new RecordingSender(record -> {
            firstSendStarted.countDown();
            await(releaseFirstSend);
            return InvoiceAcknowledgment.accepted(record.filename());
        });
        service = startedService(sender);

        Path file = inbox.resolve("duplicate.xml");
        write(file, "<invoice/>");
        assertTrue(firstSendStarted.await(WAIT_MS, TimeUnit.MILLISECONDS));
        sender.take();
        write(file, "<invoice>modified</invoice>");
        releaseFirstSend.countDown();

        assertMoved("duplicate.xml");
        assertNoSendWithin(sender, 250);
        assertEquals(1, sender.totalCount());
    }

    @Test
    void fileWrittenInChunksIsNotSentBeforeItBecomesStable() throws Exception {
        RecordingSender sender = acceptedSender();
        service = service(sender, 1, 10, RECONCILIATION_INTERVAL_MS, RETRY_DELAY_MS, 50, 3, 600, MAX_XML_BYTES);
        service.start();

        Path file = inbox.resolve("chunked.xml");
        Files.writeString(file, "<invoice>", StandardCharsets.UTF_8);
        assertNoSendWithin(sender, 70);
        Files.writeString(file, "<id>1</id></invoice>", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);

        SendRecord record = sender.take();
        assertEquals("chunked.xml", record.filename());
        assertEquals("<invoice><id>1</id></invoice>", new String(record.content(), StandardCharsets.UTF_8));
    }

    @Test
    void fileThatKeepsChangingReachesStabilityTimeoutAndIsNotSent() throws Exception {
        RecordingSender sender = acceptedSender();
        service = service(sender, 1, 10, 40, 1_000, 30, 3, 140, MAX_XML_BYTES);
        service.start();
        Path file = inbox.resolve("unstable.xml");
        Files.writeString(file, "start", StandardCharsets.UTF_8);
        AtomicBoolean writing = new AtomicBoolean(true);
        Thread writer = new Thread(() -> {
            while (writing.get()) {
                try {
                    Files.writeString(file, "x", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
                    Thread.sleep(15);
                } catch (IOException | InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "unstable-test-writer");
        writer.start();

        try {
            assertNoSendWithin(sender, 350);
            assertEquals(0, sender.totalCount());
        } finally {
            writing.set(false);
            writer.interrupt();
            writer.join(WAIT_MS);
        }
    }

    @Test
    void fileChangedDuringReadingIsNotSent() throws Exception {
        AtomicBoolean changed = new AtomicBoolean(false);
        RecordingSender sender = acceptedSender();
        service = service(
                sender,
                1,
                10,
                RECONCILIATION_INTERVAL_MS,
                1_000,
                STABILITY_INTERVAL_MS,
                STABILITY_REQUIRED_CHECKS,
                STABILITY_MAX_WAIT_MS,
                MAX_XML_BYTES,
                () -> {
                    if (changed.compareAndSet(false, true)) {
                        try {
                            Files.writeString(inbox.resolve("changed.xml"), "changed", StandardCharsets.UTF_8,
                                    java.nio.file.StandardOpenOption.APPEND);
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                });
        service.start();

        write(inbox.resolve("changed.xml"), "<invoice/>");

        assertNoSendWithin(sender, 300);
    }

    @Test
    void oversizedXmlIsNotReadOrSent() throws Exception {
        RecordingSender sender = acceptedSender();
        service = service(sender, 1, 10, RECONCILIATION_INTERVAL_MS, 1_000, STABILITY_INTERVAL_MS, STABILITY_REQUIRED_CHECKS, STABILITY_MAX_WAIT_MS, 4);
        service.start();

        write(inbox.resolve("large.xml"), "<invoice/>");

        assertNoSendWithin(sender, 300);
        assertEquals(0, sender.totalCount());
        assertTrue(Files.exists(inbox.resolve("large.xml")));
    }

    @Test
    void destinationCollisionDoesNotOverwriteExistingProcessedContent() throws Exception {
        Files.createDirectories(processed);
        write(processed.resolve("invoice.xml"), "existing");
        service = startedService(acceptedSender());

        write(inbox.resolve("invoice.xml"), "new");

        assertMoved("invoice-1.xml");
        assertEquals("existing", Files.readString(processed.resolve("invoice.xml")));
        assertEquals("new", Files.readString(processed.resolve("invoice-1.xml")));
    }

    @Test
    void queueSaturationDoesNotLoseFileAndReconciliationLaterProcessesIt() throws Exception {
        CountDownLatch firstSendStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstSend = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        RecordingSender sender = new RecordingSender(record -> {
            if (first.compareAndSet(true, false)) {
                firstSendStarted.countDown();
                await(releaseFirstSend);
            }
            return InvoiceAcknowledgment.accepted(record.filename());
        });
        service = service(sender, 1, 1, 50, 0, STABILITY_INTERVAL_MS, STABILITY_REQUIRED_CHECKS, STABILITY_MAX_WAIT_MS, MAX_XML_BYTES);
        service.start();

        write(inbox.resolve("a.xml"), "<invoice>a</invoice>");
        assertTrue(firstSendStarted.await(WAIT_MS, TimeUnit.MILLISECONDS));
        write(inbox.resolve("b.xml"), "<invoice>b</invoice>");
        write(inbox.resolve("c.xml"), "<invoice>c</invoice>");
        releaseFirstSend.countDown();

        assertEventually(() -> Files.exists(processed.resolve("a.xml"))
                && Files.exists(processed.resolve("b.xml"))
                && Files.exists(processed.resolve("c.xml")), 3_000);
        assertEquals(3, sender.totalCount());
    }

    @Test
    void multipleFilesAreProcessedWithConfiguredWorkerLimit() throws Exception {
        int workerLimit = 2;
        CountDownLatch twoWorkersActive = new CountDownLatch(workerLimit);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        RecordingSender sender = new RecordingSender(record -> {
            twoWorkersActive.countDown();
            await(releaseWorkers);
            return InvoiceAcknowledgment.accepted(record.filename());
        });
        service = service(sender, workerLimit, 10, RECONCILIATION_INTERVAL_MS, RETRY_DELAY_MS, STABILITY_INTERVAL_MS, STABILITY_REQUIRED_CHECKS, STABILITY_MAX_WAIT_MS, MAX_XML_BYTES);
        service.start();

        for (int i = 0; i < 5; i++) {
            write(inbox.resolve("worker-" + i + ".xml"), "<invoice/>");
        }

        assertTrue(twoWorkersActive.await(WAIT_MS, TimeUnit.MILLISECONDS));
        assertEquals(workerLimit, sender.maxActive());
        releaseWorkers.countDown();
        assertEventually(() -> sender.totalCount() == 5);
        assertTrue(sender.maxActive() <= workerLimit);
    }

    @Test
    void closeStopsMonitoringAndWorkers() throws Exception {
        RecordingSender sender = acceptedSender();
        service = startedService(sender);

        service.close();
        write(inbox.resolve("after-close.xml"), "<invoice/>");

        assertNoSendWithin(sender, 250);
    }

    @Test
    void repeatedCloseIsSafe() throws Exception {
        service = startedService(acceptedSender());

        service.close();
        service.close();

        assertTrue(Files.isDirectory(inbox));
    }

    @Test
    void repeatedStartIsRejected() throws Exception {
        service = startedService(acceptedSender());

        assertThrows(IllegalStateException.class, service::start);
    }

    private WatcherService startedService(RecordingSender sender) throws IOException {
        WatcherService started = service(sender);
        started.start();
        return started;
    }

    private WatcherService service(RecordingSender sender) {
        return service(
                sender,
                2,
                10,
                RECONCILIATION_INTERVAL_MS,
                RETRY_DELAY_MS,
                STABILITY_INTERVAL_MS,
                STABILITY_REQUIRED_CHECKS,
                STABILITY_MAX_WAIT_MS,
                MAX_XML_BYTES);
    }

    private WatcherService service(
            RecordingSender sender,
            int workerThreads,
            int queueCapacity,
            long reconciliationIntervalMs,
            long retryDelayMs,
            long stabilityIntervalMs,
            int stabilityRequiredChecks,
            long stabilityMaxWaitMs,
            int maxXmlBytes) {
        return service(
                sender,
                workerThreads,
                queueCapacity,
                reconciliationIntervalMs,
                retryDelayMs,
                stabilityIntervalMs,
                stabilityRequiredChecks,
                stabilityMaxWaitMs,
                maxXmlBytes,
                () -> {
                });
    }

    private WatcherService service(
            RecordingSender sender,
            int workerThreads,
            int queueCapacity,
            long reconciliationIntervalMs,
            long retryDelayMs,
            long stabilityIntervalMs,
            int stabilityRequiredChecks,
            long stabilityMaxWaitMs,
            int maxXmlBytes,
            Runnable afterFileReadHook) {
        return new WatcherService(
                inbox,
                processed,
                workerThreads,
                queueCapacity,
                reconciliationIntervalMs,
                retryDelayMs,
                stabilityIntervalMs,
                stabilityRequiredChecks,
                stabilityMaxWaitMs,
                maxXmlBytes,
                sender,
                afterFileReadHook);
    }

    private static RecordingSender acceptedSender() {
        return new RecordingSender(record -> InvoiceAcknowledgment.accepted(record.filename()));
    }

    private void write(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    private void assertMoved(String filename) throws Exception {
        assertEventually(() -> Files.exists(processed.resolve(filename)));
    }

    private static void assertNoSendWithin(RecordingSender sender, long millis) throws InterruptedException {
        assertNull(sender.poll(millis));
    }

    private static void assertEventually(BooleanSupplier condition) throws InterruptedException {
        assertEventually(condition, WAIT_MS);
    }

    private static void assertEventually(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean(), "condition was not satisfied before timeout");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_MS, TimeUnit.MILLISECONDS)) {
                throw new AssertionError("timed out waiting for latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while waiting for latch", e);
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private record SendRecord(String filename, byte[] content) {
    }

    @FunctionalInterface
    private interface SendBehavior {
        InvoiceAcknowledgment respond(SendRecord record) throws ParserCommunicationException;
    }

    private static final class RecordingSender implements InvoiceSender {
        private final BlockingQueue<SendRecord> sends = new LinkedBlockingQueue<>();
        private final AtomicInteger totalCount = new AtomicInteger();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger maxActive = new AtomicInteger();
        private final SendBehavior behavior;

        private RecordingSender(SendBehavior behavior) {
            this.behavior = behavior;
        }

        @Override
        public InvoiceAcknowledgment send(String filename, byte[] xmlContent) throws ParserCommunicationException {
            int activeCount = active.incrementAndGet();
            maxActive.updateAndGet(previous -> Math.max(previous, activeCount));
            SendRecord record = new SendRecord(filename, xmlContent.clone());
            sends.add(record);
            totalCount.incrementAndGet();
            try {
                return behavior.respond(record);
            } finally {
                active.decrementAndGet();
            }
        }

        private SendRecord take() throws InterruptedException {
            SendRecord record = sends.poll(WAIT_MS, TimeUnit.MILLISECONDS);
            assertTrue(record != null, "timed out waiting for send");
            return record;
        }

        private SendRecord poll(long millis) throws InterruptedException {
            return sends.poll(millis, TimeUnit.MILLISECONDS);
        }

        private int totalCount() {
            return totalCount.get();
        }

        private int maxActive() {
            return maxActive.get();
        }
    }
}
