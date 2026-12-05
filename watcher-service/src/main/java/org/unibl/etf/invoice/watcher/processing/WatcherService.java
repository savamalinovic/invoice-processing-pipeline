package org.unibl.etf.invoice.watcher.processing;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_CREATE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_DELETE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY;
import static java.nio.file.StandardWatchEventKinds.OVERFLOW;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.tcp.InvoiceAckStatus;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.watcher.config.WatcherConfig;
import org.unibl.etf.invoice.watcher.tcp.ParserCommunicationException;

public class WatcherService implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(WatcherService.class);
    private static final long SHUTDOWN_TIMEOUT_MS = 5_000L;
    private static final int READ_BUFFER_BYTES = 8192;
    private static final int MAX_DESTINATION_ATTEMPTS = 10_000;
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final Path inboxPath;
    private final Path processedPath;
    private final Path normalizedInboxPath;
    private final Path normalizedProcessedPath;
    private final int workerThreadCount;
    private final int queueCapacity;
    private final long reconciliationIntervalMs;
    private final long retryDelayMs;
    private final long stabilityCheckIntervalMs;
    private final int stabilityRequiredChecks;
    private final long stabilityMaxWaitMs;
    private final int maxXmlBytes;
    private final InvoiceSender invoiceSender;
    private final Runnable afterFileReadHook;
    private final ArrayBlockingQueue<Path> queue;
    private final Set<Path> inFlightPaths = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<Path, Long> unsuccessfulAttemptTimes = new ConcurrentHashMap<>();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final List<Thread> workerThreads = new ArrayList<>();

    private volatile WatchService watchService;
    private volatile Thread eventThread;
    private volatile ScheduledExecutorService reconciliationExecutor;

    public WatcherService(WatcherConfig config, InvoiceSender invoiceSender) {
        this(
                config.getWatcherInboxPath(),
                config.getWatcherProcessedPath(),
                config.getWatcherWorkerThreads(),
                config.getWatcherQueueCapacity(),
                config.getWatcherReconciliationIntervalMs(),
                config.getWatcherRetryDelayMs(),
                config.getWatcherFileStabilityCheckIntervalMs(),
                config.getWatcherFileStabilityRequiredChecks(),
                config.getWatcherFileStabilityMaxWaitMs(),
                config.getParserTcpMaxXmlBytes(),
                invoiceSender);
    }

    WatcherService(
            Path inboxPath,
            Path processedPath,
            int workerThreadCount,
            int queueCapacity,
            long reconciliationIntervalMs,
            long retryDelayMs,
            long stabilityCheckIntervalMs,
            int stabilityRequiredChecks,
            long stabilityMaxWaitMs,
            int maxXmlBytes,
            InvoiceSender invoiceSender) {
        this(
                inboxPath,
                processedPath,
                workerThreadCount,
                queueCapacity,
                reconciliationIntervalMs,
                retryDelayMs,
                stabilityCheckIntervalMs,
                stabilityRequiredChecks,
                stabilityMaxWaitMs,
                maxXmlBytes,
                invoiceSender,
                () -> {
                });
    }

    WatcherService(
            Path inboxPath,
            Path processedPath,
            int workerThreadCount,
            int queueCapacity,
            long reconciliationIntervalMs,
            long retryDelayMs,
            long stabilityCheckIntervalMs,
            int stabilityRequiredChecks,
            long stabilityMaxWaitMs,
            int maxXmlBytes,
            InvoiceSender invoiceSender,
            Runnable afterFileReadHook) {
        this.inboxPath = requirePath(inboxPath, "inboxPath");
        this.processedPath = requirePath(processedPath, "processedPath");
        this.normalizedInboxPath = normalize(this.inboxPath);
        this.normalizedProcessedPath = normalize(this.processedPath);
        if (normalizedInboxPath.equals(normalizedProcessedPath)) {
            throw new IllegalArgumentException("inboxPath and processedPath must not resolve to the same directory");
        }
        if (workerThreadCount <= 0) {
            throw new IllegalArgumentException("workerThreadCount must be greater than zero");
        }
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be greater than zero");
        }
        if (reconciliationIntervalMs <= 0) {
            throw new IllegalArgumentException("reconciliationIntervalMs must be greater than zero");
        }
        if (retryDelayMs < 0) {
            throw new IllegalArgumentException("retryDelayMs must be zero or greater");
        }
        if (stabilityCheckIntervalMs <= 0) {
            throw new IllegalArgumentException("stabilityCheckIntervalMs must be greater than zero");
        }
        if (stabilityRequiredChecks < 2) {
            throw new IllegalArgumentException("stabilityRequiredChecks must be at least 2");
        }
        if (stabilityMaxWaitMs < stabilityCheckIntervalMs) {
            throw new IllegalArgumentException("stabilityMaxWaitMs must be greater than or equal to stabilityCheckIntervalMs");
        }
        if (maxXmlBytes <= 0) {
            throw new IllegalArgumentException("maxXmlBytes must be greater than zero");
        }

        this.workerThreadCount = workerThreadCount;
        this.queueCapacity = queueCapacity;
        this.reconciliationIntervalMs = reconciliationIntervalMs;
        this.retryDelayMs = retryDelayMs;
        this.stabilityCheckIntervalMs = stabilityCheckIntervalMs;
        this.stabilityRequiredChecks = stabilityRequiredChecks;
        this.stabilityMaxWaitMs = stabilityMaxWaitMs;
        this.maxXmlBytes = maxXmlBytes;
        this.invoiceSender = Objects.requireNonNull(invoiceSender, "invoiceSender must not be null");
        this.afterFileReadHook = Objects.requireNonNull(afterFileReadHook, "afterFileReadHook must not be null");
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
    }

    public void start() throws IOException {
        if (closed.get()) {
            throw new IllegalStateException("Watcher service has been closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("Watcher service has already been started");
        }

        LOGGER.info("Watcher startup beginning");
        LOGGER.info("Watcher configured paths inbox={} processed={}", normalizedInboxPath, normalizedProcessedPath);
        LOGGER.info("Watcher worker configuration workerCount={} queueCapacity={}", workerThreadCount, queueCapacity);

        try {
            setupDirectories();
            WatchService createdWatchService = normalizedInboxPath.getFileSystem().newWatchService();
            watchService = createdWatchService;
            normalizedInboxPath.register(createdWatchService, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE);

            startWorkers();
            startEventThread();
            startReconciliationExecutor();
            scanInboxSafely();
            LOGGER.info("Watcher started");
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Watcher startup failed", e);
            close();
            throw e;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        LOGGER.info("Watcher shutdown beginning");
        closeWatchService();
        shutdownReconciliationExecutor();
        interruptWorkers();
        interruptEventThread();
        waitForThreads();
        LOGGER.info("Watcher shutdown completed");
    }

    private void setupDirectories() throws IOException {
        try {
            Files.createDirectories(normalizedInboxPath);
            Files.createDirectories(normalizedProcessedPath);
            if (!Files.isDirectory(normalizedInboxPath, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Inbox path is not a directory: " + normalizedInboxPath);
            }
            if (!Files.isDirectory(normalizedProcessedPath, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Processed path is not a directory: " + normalizedProcessedPath);
            }
        } catch (IOException e) {
            LOGGER.error("Watcher directory setup failure inbox={} processed={}",
                    normalizedInboxPath,
                    normalizedProcessedPath,
                    e);
            throw e;
        }
    }

    private void startWorkers() {
        AtomicInteger sequence = new AtomicInteger(1);
        for (int i = 0; i < workerThreadCount; i++) {
            Thread workerThread = new Thread(this::workerLoop, "watcher-worker-" + sequence.getAndIncrement());
            workerThread.setDaemon(false);
            workerThreads.add(workerThread);
            workerThread.start();
        }
    }

    private void startEventThread() {
        eventThread = new Thread(this::watchEventLoop, "watcher-events");
        eventThread.setDaemon(false);
        eventThread.start();
    }

    private void startReconciliationExecutor() {
        reconciliationExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "watcher-reconciliation");
            thread.setDaemon(false);
            return thread;
        });
        // Revisit files left in the inbox even if no new filesystem event arrives.
        reconciliationExecutor.scheduleWithFixedDelay(
                this::scanInboxSafely,
                reconciliationIntervalMs,
                reconciliationIntervalMs,
                TimeUnit.MILLISECONDS);
    }

    private void watchEventLoop() {
        while (!closed.get()) {
            WatchKey key;
            try {
                key = watchService.take();
            } catch (ClosedWatchServiceException e) {
                if (!closed.get()) {
                    LOGGER.error("Watcher WatchService closed unexpectedly", e);
                }
                return;
            } catch (InterruptedException e) {
                if (!closed.get()) {
                    LOGGER.error("Watcher event loop interrupted unexpectedly", e);
                }
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                if (!closed.get()) {
                    LOGGER.error("Unexpected Watcher event-loop failure", e);
                }
                return;
            }

            if (!processWatchKey(key)) {
                return;
            }
        }
    }

    private boolean processWatchKey(WatchKey key) {
        try {
            for (WatchEvent<?> event : key.pollEvents()) {
                processWatchEvent(event);
            }
        } catch (RuntimeException e) {
            if (!closed.get()) {
                LOGGER.error("Unexpected Watcher event processing failure", e);
            }
        } finally {
            boolean valid = key.reset();
            if (!valid && !closed.get()) {
                LOGGER.warn("Watcher WatchKey invalidated unexpectedly inbox={}", normalizedInboxPath);
            }
            return valid;
        }
    }

    private void processWatchEvent(WatchEvent<?> event) {
        try {
            WatchEvent.Kind<?> kind = event.kind();
            if (kind == OVERFLOW) {
                LOGGER.warn("Watcher WatchService OVERFLOW detected; requesting reconciliation scan");
                requestReconciliation();
                return;
            }

            Path eventPath = eventPath(event);
            if (eventPath == null) {
                LOGGER.debug("Watcher ignored event without path kind={}", kind.name());
                return;
            }

            Path candidatePath = normalize(normalizedInboxPath.resolve(eventPath));
            if (kind == ENTRY_CREATE) {
                enqueueCandidate(candidatePath, "watch-create");
            } else if (kind == ENTRY_MODIFY) {
                LOGGER.debug("Watcher modification event received filename={}", filename(candidatePath));
                enqueueCandidate(candidatePath, "watch-modify");
            } else if (kind == ENTRY_DELETE) {
                clearTracking(candidatePath);
            }
        } catch (RuntimeException e) {
            if (!closed.get()) {
                LOGGER.error("Unexpected Watcher event handling failure", e);
            }
        }
    }

    private static Path eventPath(WatchEvent<?> event) {
        Object context = event.context();
        return context instanceof Path path ? path : null;
    }

    private void requestReconciliation() {
        ScheduledExecutorService executor = reconciliationExecutor;
        if (executor == null || executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(this::scanInboxSafely);
        } catch (RuntimeException e) {
            if (!closed.get()) {
                LOGGER.error("Could not request Watcher reconciliation scan", e);
            }
        }
    }

    private void scanInboxSafely() {
        if (closed.get()) {
            return;
        }

        LOGGER.debug("Watcher reconciliation scan beginning inbox={}", normalizedInboxPath);
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(normalizedInboxPath)) {
            for (Path path : stream) {
                try {
                    enqueueCandidate(path, "reconciliation");
                } catch (RuntimeException e) {
                    LOGGER.error("Watcher reconciliation isolated file failure path={}", path, e);
                }
            }
        } catch (IOException e) {
            if (!closed.get()) {
                LOGGER.error("Watcher reconciliation scan failed inbox={}", normalizedInboxPath, e);
            }
        } finally {
            LOGGER.debug("Watcher reconciliation scan ending inbox={}", normalizedInboxPath);
        }
    }

    private void enqueueCandidate(Path path, String source) {
        Candidate candidate = candidateFor(path);
        if (!candidate.eligible()) {
            LOGGER.debug("Watcher ignored file path={} reason={}", normalize(path), candidate.reason());
            return;
        }

        Path normalizedPath = candidate.path();
        if (!retryDelayElapsed(normalizedPath)) {
            return;
        }

        LOGGER.info("Watcher file detected filename={} source={}", filename(normalizedPath), source);
        if (!inFlightPaths.add(normalizedPath)) {
            LOGGER.debug("Watcher file already queued or processing filename={}", filename(normalizedPath));
            return;
        }

        if (queue.offer(normalizedPath)) {
            LOGGER.info(
                    "Watcher file enqueued filename={} queueSize={} queueCapacity={}",
                    filename(normalizedPath),
                    queue.size(),
                    queueCapacity);
            return;
        }

        inFlightPaths.remove(normalizedPath);
        LOGGER.warn(
                "Watcher queue full filename={} queueSize={} queueCapacity={}",
                filename(normalizedPath),
                queue.size(),
                queueCapacity);
    }

    private Candidate candidateFor(Path path) {
        Path normalizedPath = normalize(path);
        if (!normalizedInboxPath.equals(normalizedPath.getParent())) {
            return Candidate.ineligible(normalizedPath, "not directly inside inbox");
        }
        if (Files.isSymbolicLink(normalizedPath)) {
            return Candidate.ineligible(normalizedPath, "symbolic link");
        }
        if (!Files.exists(normalizedPath, LinkOption.NOFOLLOW_LINKS)) {
            return Candidate.ineligible(normalizedPath, "does not exist");
        }
        if (!Files.isRegularFile(normalizedPath, LinkOption.NOFOLLOW_LINKS)) {
            return Candidate.ineligible(normalizedPath, "not a regular file");
        }
        if (!filename(normalizedPath).toLowerCase(Locale.ROOT).endsWith(".xml")) {
            return Candidate.ineligible(normalizedPath, "not an XML file");
        }
        return Candidate.eligible(normalizedPath);
    }

    private boolean retryDelayElapsed(Path path) {
        Long unsuccessfulAttemptTime = unsuccessfulAttemptTimes.get(path);
        if (unsuccessfulAttemptTime == null || retryDelayMs == 0) {
            return true;
        }

        long retryAt = unsuccessfulAttemptTime + retryDelayMs;
        long remainingMs = retryAt - now();
        if (remainingMs <= 0) {
            return true;
        }

        LOGGER.debug("Watcher retry-delay file skipped filename={} retryDelayRemainingMs={}",
                filename(path),
                remainingMs);
        return false;
    }

    private void workerLoop() {
        while (!closed.get()) {
            Path path;
            try {
                path = queue.take();
            } catch (InterruptedException e) {
                if (closed.get()) {
                    Thread.currentThread().interrupt();
                    return;
                }
                LOGGER.warn("Watcher worker interrupted while service is still running");
                continue;
            } catch (RuntimeException e) {
                LOGGER.error("Unexpected Watcher worker failure while taking from queue", e);
                continue;
            }

            try {
                processQueuedPath(path);
            } catch (RuntimeException e) {
                LOGGER.error("Unexpected Watcher worker failure filename={}", filename(path), e);
            } finally {
                inFlightPaths.remove(path);
            }
        }
    }

    private void processQueuedPath(Path path) {
        Candidate candidate = candidateFor(path);
        if (!candidate.eligible()) {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                clearTracking(path);
            }
            LOGGER.debug("Watcher skipped queued file path={} reason={}", path, candidate.reason());
            return;
        }

        String filename = filename(path);
        LOGGER.info("Watcher processing started filename={}", filename);

        StabilityResult stabilityResult = waitForStableFile(path);
        if (stabilityResult.status() == StabilityStatus.MISSING) {
            clearTracking(path);
            return;
        }
        if (stabilityResult.status() == StabilityStatus.INTERRUPTED) {
            Thread.currentThread().interrupt();
            return;
        }
        if (stabilityResult.status() == StabilityStatus.UNSTABLE) {
            LOGGER.warn("Watcher file did not become stable filename={}", filename);
            markUnsuccessful(path);
            return;
        }
        if (stabilityResult.status() == StabilityStatus.READ_ERROR) {
            LOGGER.error("Watcher file stability check failed filename={} message={}",
                    filename,
                    safeMessage(stabilityResult.error().getMessage()));
            markUnsuccessful(path);
            return;
        }

        BasicFileAttributes stableAttributes = stabilityResult.attributes();
        if (stableAttributes.size() > maxXmlBytes) {
            LOGGER.warn("Watcher oversized XML filename={} size={} maxXmlBytes={}",
                    filename,
                    stableAttributes.size(),
                    maxXmlBytes);
            markUnsuccessful(path);
            return;
        }

        ReadResult readResult = readStableFile(path, stableAttributes);
        if (readResult.status() == ReadStatus.MISSING) {
            clearTracking(path);
            return;
        }
        if (readResult.status() == ReadStatus.CHANGED) {
            LOGGER.warn("Watcher file changed while being read filename={}", filename);
            markUnsuccessful(path);
            return;
        }
        if (readResult.status() == ReadStatus.OVERSIZED) {
            LOGGER.warn("Watcher oversized XML filename={} maxXmlBytes={}", filename, maxXmlBytes);
            markUnsuccessful(path);
            return;
        }
        if (readResult.status() == ReadStatus.ERROR) {
            LOGGER.error("Watcher file read failure filename={} message={}",
                    filename,
                    safeMessage(readResult.error().getMessage()));
            markUnsuccessful(path);
            return;
        }

        sendFile(path, filename, readResult.content());
    }

    private StabilityResult waitForStableFile(Path path) {
        BasicFileAttributes previousAttributes;
        try {
            previousAttributes = readRegularFileAttributes(path);
        } catch (NoSuchFileException e) {
            return StabilityResult.missing();
        } catch (IOException e) {
            return StabilityResult.error(e);
        }

        int stableChecks = 1;
        long deadline = now() + stabilityMaxWaitMs;

        while (stableChecks < stabilityRequiredChecks) {
            long remainingMs = deadline - now();
            if (remainingMs <= 0) {
                return StabilityResult.unstable();
            }

            try {
                Thread.sleep(Math.min(stabilityCheckIntervalMs, remainingMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return StabilityResult.interrupted();
            }

            BasicFileAttributes currentAttributes;
            try {
                currentAttributes = readRegularFileAttributes(path);
            } catch (NoSuchFileException e) {
                return StabilityResult.missing();
            } catch (IOException e) {
                return StabilityResult.error(e);
            }

            if (sameFileState(previousAttributes, currentAttributes)) {
                stableChecks++;
            } else {
                stableChecks = 1;
                previousAttributes = currentAttributes;
            }

            LOGGER.debug("Watcher stability-check progress filename={} stableChecks={} requiredChecks={}",
                    filename(path),
                    stableChecks,
                    stabilityRequiredChecks);
        }

        return StabilityResult.stable(previousAttributes);
    }

    private ReadResult readStableFile(Path path, BasicFileAttributes stableAttributes) {
        ByteArrayOutputStream output = new ByteArrayOutputStream((int) Math.min(stableAttributes.size(), maxXmlBytes));
        byte[] buffer = new byte[READ_BUFFER_BYTES];

        try (InputStream input = Files.newInputStream(path, StandardOpenOption.READ)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (output.size() + read > maxXmlBytes) {
                    return ReadResult.oversized();
                }
                output.write(buffer, 0, read);
            }
        } catch (NoSuchFileException e) {
            return ReadResult.missing();
        } catch (IOException e) {
            return ReadResult.error(e);
        }

        afterFileReadHook.run();

        BasicFileAttributes afterReadAttributes;
        try {
            afterReadAttributes = readRegularFileAttributes(path);
        } catch (NoSuchFileException e) {
            return ReadResult.missing();
        } catch (IOException e) {
            return ReadResult.error(e);
        }

        // A file can change after the stability check while its bytes are being read.
        if (!sameFileState(stableAttributes, afterReadAttributes)) {
            return ReadResult.changed();
        }

        return ReadResult.success(output.toByteArray());
    }

    private void sendFile(Path path, String filename, byte[] content) {
        InvoiceAcknowledgment acknowledgment;
        try {
            acknowledgment = invoiceSender.send(filename, content);
        } catch (ParserCommunicationException e) {
            LOGGER.error("Watcher Parser communication failure filename={} message={}", filename, safeMessage(e.getMessage()));
            markUnsuccessful(path);
            return;
        }

        if (acknowledgment.getStatus() == InvoiceAckStatus.ACCEPTED) {
            LOGGER.info("Watcher ACCEPTED received filename={}", filename);
            moveAcceptedFile(path, filename);
            return;
        }

        LOGGER.warn("Watcher REJECTED acknowledgment filename={} message={}",
                filename,
                safeMessage(acknowledgment.getMessage()));
        markUnsuccessful(path);
    }

    private void moveAcceptedFile(Path path, String filename) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            clearTracking(path);
            LOGGER.warn("Watcher accepted source disappeared before move filename={}", filename);
            return;
        }

        try {
            Path destination = moveToProcessed(path);
            LOGGER.info("Watcher file moved filename={} destinationFilename={}", filename, filename(destination));
            clearRetryState(path);
        } catch (IOException e) {
            LOGGER.error("Watcher move failure filename={} message={}", filename, safeMessage(e.getMessage()));
            markUnsuccessful(path);
        }
    }

    private Path moveToProcessed(Path source) throws IOException {
        boolean collisionLogged = false;
        String originalFilename = filename(source);

        for (int attempt = 0; attempt < MAX_DESTINATION_ATTEMPTS; attempt++) {
            Path destination = destinationFor(originalFilename, attempt);
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS) && !collisionLogged) {
                LOGGER.warn("Watcher processed destination collision filename={} destinationFilename={}",
                        originalFilename,
                        filename(destination));
                collisionLogged = true;
            }
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }

            try {
                Files.move(source, destination, ATOMIC_MOVE);
                return destination;
            } catch (AtomicMoveNotSupportedException e) {
                LOGGER.warn("Watcher atomic move fallback filename={} destinationFilename={}",
                        originalFilename,
                        filename(destination));
                try {
                    Files.move(source, destination);
                    return destination;
                } catch (FileAlreadyExistsException collision) {
                    collisionLogged = true;
                }
            } catch (FileAlreadyExistsException e) {
                collisionLogged = true;
            }
        }

        throw new IOException("Could not choose a unique processed destination for " + originalFilename);
    }

    private Path destinationFor(String originalFilename, int attempt) {
        if (attempt == 0) {
            return normalizedProcessedPath.resolve(originalFilename);
        }

        int extensionIndex = originalFilename.lastIndexOf('.');
        if (extensionIndex <= 0) {
            return normalizedProcessedPath.resolve(originalFilename + "-" + attempt);
        }

        String base = originalFilename.substring(0, extensionIndex);
        String extension = originalFilename.substring(extensionIndex);
        return normalizedProcessedPath.resolve(base + "-" + attempt + extension);
    }

    private BasicFileAttributes readRegularFileAttributes(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) {
            throw new NoSuchFileException(path.toString());
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new NoSuchFileException(path.toString());
        }
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static boolean sameFileState(BasicFileAttributes first, BasicFileAttributes second) {
        return first.size() == second.size()
                && first.lastModifiedTime().equals(second.lastModifiedTime());
    }

    private void markUnsuccessful(Path path) {
        unsuccessfulAttemptTimes.put(path, now());
    }

    private void clearTracking(Path path) {
        Path normalizedPath = normalize(path);
        inFlightPaths.remove(normalizedPath);
        clearRetryState(normalizedPath);
    }

    private void clearRetryState(Path path) {
        unsuccessfulAttemptTimes.remove(normalize(path));
    }

    private void closeWatchService() {
        WatchService service = watchService;
        if (service == null) {
            return;
        }
        try {
            service.close();
        } catch (IOException e) {
            LOGGER.warn("Could not close WatchService message={}", safeMessage(e.getMessage()));
        }
    }

    private void shutdownReconciliationExecutor() {
        ScheduledExecutorService executor = reconciliationExecutor;
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        awaitExecutor(executor);
    }

    private void interruptWorkers() {
        for (Thread workerThread : workerThreads) {
            workerThread.interrupt();
        }
    }

    private void interruptEventThread() {
        Thread thread = eventThread;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void waitForThreads() {
        boolean interrupted = false;
        interrupted |= joinThread(eventThread);
        for (Thread workerThread : workerThreads) {
            interrupted |= joinThread(workerThread);
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean joinThread(Thread thread) {
        if (thread == null || thread == Thread.currentThread()) {
            return false;
        }
        try {
            thread.join(SHUTDOWN_TIMEOUT_MS);
            return false;
        } catch (InterruptedException e) {
            thread.interrupt();
            return true;
        }
    }

    private static void awaitExecutor(ScheduledExecutorService executor) {
        boolean interrupted = false;
        try {
            if (!executor.awaitTermination(SHUTDOWN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(SHUTDOWN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            interrupted = true;
            executor.shutdownNow();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private long now() {
        return System.currentTimeMillis();
    }

    private static Path requirePath(Path path, String name) {
        return Objects.requireNonNull(path, name + " must not be null");
    }

    private static Path normalize(Path path) {
        return path.toAbsolutePath().normalize();
    }

    private static String filename(Path path) {
        Path filename = path.getFileName();
        return filename == null ? path.toString() : filename.toString();
    }

    private static String safeMessage(String message) {
        if (message == null) {
            return "<none>";
        }
        String normalized = message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (normalized.length() <= MAX_SAFE_MESSAGE_LENGTH) {
            return normalized;
        }
        return normalized.substring(0, MAX_SAFE_MESSAGE_LENGTH) + "...";
    }

    private record Candidate(Path path, boolean eligible, String reason) {
        private static Candidate eligible(Path path) {
            return new Candidate(path, true, null);
        }

        private static Candidate ineligible(Path path, String reason) {
            return new Candidate(path, false, reason);
        }
    }

    private enum StabilityStatus {
        STABLE,
        UNSTABLE,
        MISSING,
        INTERRUPTED,
        READ_ERROR
    }

    private record StabilityResult(
            StabilityStatus status,
            BasicFileAttributes attributes,
            IOException error) {
        private static StabilityResult stable(BasicFileAttributes attributes) {
            return new StabilityResult(StabilityStatus.STABLE, attributes, null);
        }

        private static StabilityResult unstable() {
            return new StabilityResult(StabilityStatus.UNSTABLE, null, null);
        }

        private static StabilityResult missing() {
            return new StabilityResult(StabilityStatus.MISSING, null, null);
        }

        private static StabilityResult interrupted() {
            return new StabilityResult(StabilityStatus.INTERRUPTED, null, null);
        }

        private static StabilityResult error(IOException error) {
            return new StabilityResult(StabilityStatus.READ_ERROR, null, error);
        }
    }

    private enum ReadStatus {
        SUCCESS,
        CHANGED,
        OVERSIZED,
        MISSING,
        ERROR
    }

    private record ReadResult(
            ReadStatus status,
            byte[] content,
            IOException error) {
        private static ReadResult success(byte[] content) {
            return new ReadResult(ReadStatus.SUCCESS, content, null);
        }

        private static ReadResult changed() {
            return new ReadResult(ReadStatus.CHANGED, null, null);
        }

        private static ReadResult oversized() {
            return new ReadResult(ReadStatus.OVERSIZED, null, null);
        }

        private static ReadResult missing() {
            return new ReadResult(ReadStatus.MISSING, null, null);
        }

        private static ReadResult error(IOException error) {
            return new ReadResult(ReadStatus.ERROR, null, error);
        }
    }
}
