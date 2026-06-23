package org.unibl.etf.invoice.approvalclient.ui;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.backend.ApprovalClientBackend;
import org.unibl.etf.invoice.approvalclient.backend.ApprovalClientOperations;
import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalListener;
import org.unibl.etf.invoice.approvalclient.config.ApprovalClientConfig;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

public final class ApprovalClientRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalClientRuntime.class);
    private static final int MAX_SAFE_MESSAGE_LENGTH = 220;

    private final PendingApprovalListener listener;
    private final UiDispatcher dispatcher;
    private final ThreadPoolExecutor lifecycleExecutor;
    private final AtomicBoolean startRequested = new AtomicBoolean(false);
    private final AtomicBoolean closeRequested = new AtomicBoolean(false);
    private volatile ApprovalClientOperations backend;

    public ApprovalClientRuntime(PendingApprovalListener listener, UiDispatcher dispatcher) {
        this.listener = Objects.requireNonNull(listener, "listener must not be null");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.lifecycleExecutor = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4),
                new LifecycleThreadFactory());
    }

    public void start(StartupCallbacks callbacks) {
        Objects.requireNonNull(callbacks, "callbacks must not be null");
        if (!startRequested.compareAndSet(false, true)) {
            dispatcher.dispatch(() -> callbacks.onStartupFailed("Approval client backend startup was already requested."));
            return;
        }
        LOGGER.info("Approval client backend startup requested");
        try {
            lifecycleExecutor.execute(() -> startBackend(callbacks));
        } catch (RejectedExecutionException e) {
            LOGGER.warn("Approval client lifecycle executor rejected startup", e);
            dispatcher.dispatch(() -> callbacks.onStartupFailed("Approval client startup could not be scheduled."));
        }
    }

    public void closeAsync() {
        if (!closeRequested.compareAndSet(false, true)) {
            return;
        }
        LOGGER.info("Approval client application shutdown initiated");
        try {
            lifecycleExecutor.execute(this::closeBackend);
        } catch (RejectedExecutionException e) {
            LOGGER.warn("Approval client lifecycle executor rejected shutdown", e);
            lifecycleExecutor.shutdown();
        }
    }

    private void startBackend(StartupCallbacks callbacks) {
        try {
            ApprovalClientConfig config = new ApprovalClientConfig();
            ApprovalClientOperations createdBackend = new ApprovalClientBackend(config, listener);
            backend = createdBackend;
            createdBackend.start();
            List<PendingApprovalRequest> snapshot = createdBackend.pendingRequests();
            LOGGER.info("Approval client backend connected pendingCount={}", snapshot.size());
            dispatcher.dispatch(() -> {
                if (closeRequested.get()) {
                    return;
                }
                callbacks.onStartupSucceeded(new StartupResult(config, createdBackend, snapshot));
            });
        } catch (Exception e) {
            LOGGER.warn("Approval client backend startup failed", e);
            closeBackend();
            String safeMessage = safeMessage(e);
            dispatcher.dispatch(() -> callbacks.onStartupFailed(safeMessage));
        }
    }

    private void closeBackend() {
        try {
            ApprovalClientOperations current = backend;
            if (current != null) {
                current.close();
            }
            LOGGER.info("Approval client application shutdown completed");
        } catch (RuntimeException e) {
            LOGGER.error("Approval client backend cleanup failure", e);
        } finally {
            lifecycleExecutor.shutdown();
        }
    }

    private static String safeMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getMessage() == null) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.isBlank()) {
            message = current.getClass().getSimpleName();
        }
        String normalized = message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (normalized.length() <= MAX_SAFE_MESSAGE_LENGTH) {
            return "Could not connect to RabbitMQ: " + normalized;
        }
        return "Could not connect to RabbitMQ: " + normalized.substring(0, MAX_SAFE_MESSAGE_LENGTH) + "...";
    }

    public record StartupResult(
            ApprovalClientConfig config,
            ApprovalClientOperations backend,
            List<PendingApprovalRequest> initialSnapshot) {
    }

    public interface StartupCallbacks {
        void onStartupSucceeded(StartupResult result);

        void onStartupFailed(String safeMessage);
    }

    private static final class LifecycleThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "approval-client-lifecycle-" + sequence.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        }
    }
}
