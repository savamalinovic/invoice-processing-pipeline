package org.unibl.etf.invoice.approvalclient.backend;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.config.ApprovalClientConfig;
import org.unibl.etf.invoice.approvalclient.messaging.RabbitMqManualDecisionPublisher;
import org.unibl.etf.invoice.approvalclient.messaging.RabbitMqPendingApprovalConsumer;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;
import org.unibl.etf.invoice.approvalclient.processing.ManualDecisionEventFactory;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;

public class ApprovalClientBackend implements ApprovalClientOperations {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalClientBackend.class);

    private final RabbitMqManualDecisionPublisher publisher;
    private final PendingApprovalCoordinator coordinator;
    private final RabbitMqPendingApprovalConsumer consumer;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile boolean publisherStarted;
    private volatile boolean consumerStarted;

    public ApprovalClientBackend(ApprovalClientConfig config, PendingApprovalListener listener) {
        this(createComponents(config, listener));
    }

    private ApprovalClientBackend(Components components) {
        this(components.publisher(), components.coordinator(), components.consumer());
    }

    ApprovalClientBackend(
            RabbitMqManualDecisionPublisher publisher,
            PendingApprovalCoordinator coordinator,
            RabbitMqPendingApprovalConsumer consumer) {
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");
        this.consumer = Objects.requireNonNull(consumer, "consumer must not be null");
    }

    public void start() throws ApprovalClientBackendException {
        if (closed.get()) {
            throw new ApprovalClientBackendException("Approval client backend is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new ApprovalClientBackendException("Approval client backend has already been started");
        }
        LOGGER.info("Approval client backend startup beginning");
        try {
            publisher.start();
            publisherStarted = true;
            consumer.start();
            consumerStarted = true;
            LOGGER.info("Approval client backend startup completed");
        } catch (Exception e) {
            LOGGER.error("Approval client backend startup failure", e);
            close();
            throw new ApprovalClientBackendException("Approval client backend startup failed", e);
        }
    }

    public List<PendingApprovalRequest> pendingRequests() {
        return coordinator.snapshot();
    }

    public CompletionStage<ManualDecisionResult> approve(String requestId) {
        return coordinator.approve(requestId);
    }

    public CompletionStage<ManualDecisionResult> reject(String requestId, String reason) {
        return coordinator.reject(requestId, reason);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        LOGGER.info("Approval client backend shutdown beginning");
        if (consumerStarted) {
            closeResource("pending approval consumer", consumer);
        }
        closeResource("pending approval coordinator", coordinator);
        if (publisherStarted) {
            closeResource("manual decision publisher", publisher);
        }
        LOGGER.info("Approval client backend shutdown completed");
    }

    private static Components createComponents(
            ApprovalClientConfig config,
            PendingApprovalListener listener) {
        Objects.requireNonNull(config, "config must not be null");
        InvoiceEventJsonCodec jsonCodec = new InvoiceEventJsonCodec();
        RabbitMqManualDecisionPublisher publisher = new RabbitMqManualDecisionPublisher(config, jsonCodec);
        PendingApprovalCoordinator coordinator = new PendingApprovalCoordinator(
                new ManualDecisionEventFactory(),
                publisher,
                jsonCodec,
                listener,
                Clock.systemUTC(),
                config.getDecisionWorkerCount(),
                config.getDecisionQueueCapacity(),
                config.getRejectionReasonMaxLength(),
                config.getRabbitMqShutdownTimeoutMs());
        RabbitMqPendingApprovalConsumer consumer = new RabbitMqPendingApprovalConsumer(config, coordinator, jsonCodec);
        return new Components(publisher, coordinator, consumer);
    }

    private static void closeResource(String name, AutoCloseable resource) {
        try {
            resource.close();
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.error("Approval client backend shutdown cleanup failure resource={}", name, e);
        }
    }

    private record Components(
            RabbitMqManualDecisionPublisher publisher,
            PendingApprovalCoordinator coordinator,
            RabbitMqPendingApprovalConsumer consumer) {
    }
}
