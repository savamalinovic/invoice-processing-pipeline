package org.unibl.etf.invoice.monitor.ui;

import java.time.Clock;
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

import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;
import org.unibl.etf.invoice.monitor.config.MonitorConfig;
import org.unibl.etf.invoice.monitor.multicast.ApprovedNotificationReceiver;
import org.unibl.etf.invoice.monitor.multicast.MonitorReceiverException;
import org.unibl.etf.invoice.monitor.multicast.UdpMulticastApprovedNotificationReceiver;

public final class MonitorRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger(MonitorRuntime.class);
    private static final int MAX_SAFE_MESSAGE_LENGTH = 220;

    private final JavaFxApprovedNotificationListener listener;
    private final UiDispatcher dispatcher;
    private final ThreadPoolExecutor lifecycleExecutor;
    private final AtomicBoolean startRequested = new AtomicBoolean(false);
    private final AtomicBoolean closeRequested = new AtomicBoolean(false);

    private volatile ApprovedNotificationReceiver receiver;
    private volatile MonitorConfig config;

    public MonitorRuntime(JavaFxApprovedNotificationListener listener, UiDispatcher dispatcher) {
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
            dispatcher.dispatch(() -> callbacks.onStartupFailed("Monitor startup was already requested."));
            return;
        }
        LOGGER.info("Monitor starting");
        try {
            lifecycleExecutor.execute(() -> startReceiver(callbacks));
        } catch (RejectedExecutionException e) {
            LOGGER.error("Monitor lifecycle executor rejected startup", e);
            dispatcher.dispatch(() -> callbacks.onStartupFailed("Monitor startup could not be scheduled."));
        }
    }

    public void closeAsync() {
        if (!closeRequested.compareAndSet(false, true)) {
            return;
        }
        LOGGER.info("Monitor shutdown started");
        try {
            lifecycleExecutor.execute(this::closeReceiver);
        } catch (RejectedExecutionException e) {
            LOGGER.error("Monitor lifecycle executor rejected shutdown", e);
            lifecycleExecutor.shutdown();
        }
    }

    private void startReceiver(StartupCallbacks callbacks) {
        try {
            MonitorConfig loadedConfig = new MonitorConfig();
            config = loadedConfig;
            ApprovedNotificationReceiver createdReceiver = new UdpMulticastApprovedNotificationReceiver(
                    loadedConfig,
                    new ApprovedInvoiceNotificationJsonCodec(),
                    listener,
                    Clock.systemUTC());
            receiver = createdReceiver;
            createdReceiver.start();
            dispatcher.dispatch(() -> {
                if (!closeRequested.get()) {
                    callbacks.onStartupSucceeded(new StartupResult(loadedConfig));
                }
            });
        } catch (MonitorReceiverException | RuntimeException e) {
            LOGGER.error("Monitor receiver startup failure", e);
            closeReceiver();
            String safeMessage = safeMessage(e);
            dispatcher.dispatch(() -> callbacks.onStartupFailed(safeMessage));
        }
    }

    private void closeReceiver() {
        try {
            ApprovedNotificationReceiver current = receiver;
            if (current != null) {
                current.close();
            }
            LOGGER.info("Monitor shutdown completed");
        } catch (RuntimeException e) {
            LOGGER.error("Monitor lifecycle shutdown failure", e);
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
        if (normalized.length() > MAX_SAFE_MESSAGE_LENGTH) {
            normalized = normalized.substring(0, MAX_SAFE_MESSAGE_LENGTH) + "...";
        }
        return "Could not start multicast receiver: " + normalized;
    }

    public record StartupResult(MonitorConfig config) {
    }

    public interface StartupCallbacks {
        void onStartupSucceeded(StartupResult result);

        void onStartupFailed(String safeMessage);
    }

    private static final class LifecycleThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "monitor-client-lifecycle-" + sequence.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        }
    }
}
