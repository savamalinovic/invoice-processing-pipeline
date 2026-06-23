package org.unibl.etf.invoice.approvalclient.backend;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.messaging.ManualDecisionPublisher;
import org.unibl.etf.invoice.approvalclient.messaging.ManualDecisionPublishingException;
import org.unibl.etf.invoice.approvalclient.messaging.PendingDeliverySettlement;
import org.unibl.etf.invoice.approvalclient.messaging.PendingDeliverySettlementException;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;
import org.unibl.etf.invoice.approvalclient.processing.ManualDecisionEventFactory;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonException;
import org.unibl.etf.invoice.common.model.Invoice;

public class PendingApprovalCoordinator implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(PendingApprovalCoordinator.class);
    private static final int DEFAULT_SHUTDOWN_TIMEOUT_MS = 5000;
    private static final int MAX_SAFE_MESSAGE_LENGTH = 256;

    private final ManualDecisionEventFactory eventFactory;
    private final ManualDecisionPublisher publisher;
    private final InvoiceEventJsonCodec jsonCodec;
    private final PendingApprovalListener listener;
    private final Clock clock;
    private final int rejectionReasonMaximumLength;
    private final int shutdownTimeoutMs;
    private final ThreadPoolExecutor executor;
    private final Map<String, PendingRecord> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public PendingApprovalCoordinator(
            ManualDecisionEventFactory eventFactory,
            ManualDecisionPublisher publisher,
            InvoiceEventJsonCodec jsonCodec,
            PendingApprovalListener listener,
            Clock clock,
            int decisionWorkerCount,
            int decisionQueueCapacity,
            int rejectionReasonMaximumLength) {
        this(
                eventFactory,
                publisher,
                jsonCodec,
                listener,
                clock,
                decisionWorkerCount,
                decisionQueueCapacity,
                rejectionReasonMaximumLength,
                DEFAULT_SHUTDOWN_TIMEOUT_MS);
    }

    public PendingApprovalCoordinator(
            ManualDecisionEventFactory eventFactory,
            ManualDecisionPublisher publisher,
            InvoiceEventJsonCodec jsonCodec,
            PendingApprovalListener listener,
            Clock clock,
            int decisionWorkerCount,
            int decisionQueueCapacity,
            int rejectionReasonMaximumLength,
            int shutdownTimeoutMs) {
        this.eventFactory = Objects.requireNonNull(eventFactory, "eventFactory must not be null");
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec must not be null");
        this.listener = listener == null ? PendingApprovalListener.NO_OP : listener;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.rejectionReasonMaximumLength = requirePositive(rejectionReasonMaximumLength, "rejectionReasonMaximumLength");
        this.shutdownTimeoutMs = requirePositive(shutdownTimeoutMs, "shutdownTimeoutMs");
        this.executor = new ThreadPoolExecutor(
                requirePositive(decisionWorkerCount, "decisionWorkerCount"),
                decisionWorkerCount,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(requirePositive(decisionQueueCapacity, "decisionQueueCapacity")),
                new DecisionThreadFactory());
    }

    public void register(InvoiceEvent pendingEvent, PendingDeliverySettlement settlement)
            throws PendingApprovalRegistrationException {
        if (closed.get()) {
            throw new PendingApprovalRegistrationException("Pending approval coordinator is closed");
        }
        validatePendingEvent(pendingEvent);
        Objects.requireNonNull(settlement, "settlement must not be null");

        String requestId = pendingEvent.getMessageId();
        String receivedTimestamp = Instant.now(clock).toString();
        InvoiceEvent internalEvent = copyEvent(pendingEvent);
        PendingApprovalRequest request = new PendingApprovalRequest(requestId, receivedTimestamp, pendingEvent, jsonCodec);
        PendingRecord record = new PendingRecord(requestId, receivedTimestamp, internalEvent, settlement);
        PendingRecord existing = pending.putIfAbsent(requestId, record);
        if (existing != null) {
            LOGGER.warn("Duplicate pending approval request ignored requestId={} invoiceId={}",
                    requestId,
                    invoiceId(pendingEvent));
            throw new PendingApprovalRegistrationException("Duplicate active pending approval request requestId="
                    + requestId);
        }
        LOGGER.info("Pending approval request registered requestId={} invoiceId={} pendingCount={}",
                requestId,
                invoiceId(pendingEvent),
                pending.size());
        notifyAdded(request);
    }

    public List<PendingApprovalRequest> snapshot() {
        List<PendingApprovalRequest> snapshot = new ArrayList<>();
        pending.values().stream()
                .sorted(Comparator.comparing(PendingRecord::receivedTimestamp).thenComparing(PendingRecord::requestId))
                .forEach(record -> snapshot.add(record.toRequest(jsonCodec)));
        return List.copyOf(snapshot);
    }

    public CompletionStage<ManualDecisionResult> approve(String requestId) {
        return submitDecision(requestId, Decision.APPROVE, null);
    }

    public CompletionStage<ManualDecisionResult> reject(String requestId, String reason) {
        try {
            ManualDecisionEventFactory.validateUserReason(reason, rejectionReasonMaximumLength);
        } catch (RuntimeException e) {
            LOGGER.warn("Invalid manual rejection reason requestId={} reason={}", requestId, safeMessage(e.getMessage()));
            return failedStage(e);
        }
        return submitDecision(requestId, Decision.REJECT, reason);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (!pending.isEmpty()) {
            LOGGER.warn("Pending approval coordinator shutdown with unresolved requests pendingCount={}", pending.size());
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownTimeoutMs, TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    private CompletionStage<ManualDecisionResult> submitDecision(String requestId, Decision decision, String reason) {
        String normalizedRequestId = requireRequestId(requestId);
        PendingRecord record = pending.get(normalizedRequestId);
        if (record == null) {
            return failedStage(new IllegalArgumentException("Unknown pending approval request " + normalizedRequestId));
        }
        if (closed.get()) {
            return failedStage(new IllegalStateException("Pending approval coordinator is closed"));
        }
        if (!record.state.compareAndSet(DecisionState.PENDING, DecisionState.DECIDING)) {
            return failedStage(new IllegalStateException("Pending approval request is already being decided"));
        }

        CompletableFuture<ManualDecisionResult> future = new CompletableFuture<>();
        try {
            executor.execute(() -> decide(record, decision, reason, future));
            LOGGER.debug("Manual decision submitted requestId={} decision={}", normalizedRequestId, decision);
        } catch (RejectedExecutionException e) {
            record.state.compareAndSet(DecisionState.DECIDING, DecisionState.PENDING);
            future.completeExceptionally(new IllegalStateException("Manual decision executor is saturated", e));
        }
        return future;
    }

    private void decide(
            PendingRecord record,
            Decision decision,
            String reason,
            CompletableFuture<ManualDecisionResult> future) {
        InvoiceEvent outgoing;
        String routingKey;
        try {
            outgoing = decision == Decision.APPROVE
                    ? eventFactory.createApprovedEvent(record.internalEvent)
                    : eventFactory.createRejectedEvent(record.internalEvent, reason, rejectionReasonMaximumLength);
            routingKey = routingKeyFor(outgoing);
        } catch (RuntimeException e) {
            record.state.set(DecisionState.PENDING);
            notifyDecisionFailed(record.requestId, safeMessage(e.getMessage()));
            future.completeExceptionally(e);
            return;
        }

        String invoiceId = invoiceId(outgoing);
        try {
            publisher.publish(routingKey, outgoing);
        } catch (ManualDecisionPublishingException e) {
            LOGGER.warn("Manual decision publication failure requestId={} invoiceId={} status={} reason={}",
                    record.requestId,
                    invoiceId,
                    outgoing.getStatus(),
                    safeMessage(e.getMessage()));
            record.state.set(DecisionState.PENDING);
            notifyDecisionFailed(record.requestId, "Decision publication failed");
            future.completeExceptionally(e);
            return;
        }

        try {
            record.settlement.acknowledge();
        } catch (PendingDeliverySettlementException e) {
            LOGGER.warn("Source ACK failure after confirmed manual decision publication requestId={} invoiceId={} outgoingMessageId={}",
                    record.requestId,
                    invoiceId,
                    outgoing.getMessageId(),
                    e);
            record.state.set(DecisionState.RESOLVED);
            pending.remove(record.requestId, record);
            notifyRemoved(record.requestId);
            notifyDecisionFailed(record.requestId,
                    "Decision was published, but source ACK failed; duplicate decision events are possible");
            future.completeExceptionally(new IllegalStateException(
                    "Manual decision publication succeeded but source ACK failed; outcome is uncertain", e));
            return;
        }

        record.state.set(DecisionState.RESOLVED);
        pending.remove(record.requestId, record);
        notifyRemoved(record.requestId);
        LOGGER.info("Pending approval request resolved requestId={} invoiceId={} status={} outgoingMessageId={}",
                record.requestId,
                invoiceId,
                outgoing.getStatus(),
                outgoing.getMessageId());
        future.complete(new ManualDecisionResult(
                record.requestId,
                invoiceId,
                outgoing.getStatus(),
                outgoing.getMessageId(),
                outgoing.getEventTimestamp()));
    }

    private String routingKeyFor(InvoiceEvent outgoing) {
        if (outgoing.getStatus() == InvoiceStatus.APPROVED) {
            return RabbitMqTopology.ROUTING_APPROVED;
        }
        if (outgoing.getStatus() == InvoiceStatus.REJECTED) {
            return RabbitMqTopology.ROUTING_REJECTED;
        }
        throw new IllegalArgumentException("Unsupported manual decision status " + outgoing.getStatus());
    }

    private InvoiceEvent copyEvent(InvoiceEvent event) throws PendingApprovalRegistrationException {
        try {
            return jsonCodec.deserialize(jsonCodec.serialize(event));
        } catch (InvoiceEventJsonException e) {
            throw new PendingApprovalRegistrationException("Could not detach pending approval event", e);
        }
    }

    private void notifyAdded(PendingApprovalRequest request) {
        try {
            listener.onPendingApprovalAdded(request);
        } catch (RuntimeException e) {
            LOGGER.warn("Pending approval listener callback failure callback=added requestId={}",
                    request.getRequestId(), e);
        }
    }

    private void notifyRemoved(String requestId) {
        try {
            listener.onPendingApprovalRemoved(requestId);
        } catch (RuntimeException e) {
            LOGGER.warn("Pending approval listener callback failure callback=removed requestId={}", requestId, e);
        }
    }

    private void notifyDecisionFailed(String requestId, String safeMessage) {
        try {
            listener.onDecisionFailed(requestId, safeMessage);
        } catch (RuntimeException e) {
            LOGGER.warn("Pending approval listener callback failure callback=decisionFailed requestId={}", requestId, e);
        }
    }

    private static void validatePendingEvent(InvoiceEvent event) throws PendingApprovalRegistrationException {
        if (event == null) {
            throw new PendingApprovalRegistrationException("Pending event must not be null");
        }
        if (event.getStatus() != InvoiceStatus.PENDING_APPROVAL) {
            throw new PendingApprovalRegistrationException("Pending event status must be PENDING_APPROVAL");
        }
        if (event.getMessageId() == null || event.getMessageId().isBlank()) {
            throw new PendingApprovalRegistrationException("Pending event messageId must not be blank");
        }
        Invoice invoice = event.getInvoice();
        if (invoice == null) {
            throw new PendingApprovalRegistrationException("Pending event invoice must not be null");
        }
        if (invoice.getId() == null || invoice.getId().isBlank()) {
            throw new PendingApprovalRegistrationException("Invoice ID must not be blank");
        }
        if (invoice.getTotalBam() == null) {
            throw new PendingApprovalRegistrationException("Invoice totalBam must not be null");
        }
        if (invoice.getTotalBam().compareTo(BigDecimal.ZERO) <= 0) {
            throw new PendingApprovalRegistrationException("Invoice totalBam must be greater than zero");
        }
        if (invoice.getRateSource() == null) {
            throw new PendingApprovalRegistrationException("Invoice rateSource must not be null");
        }
        if (event.getRetryCount() < 0) {
            throw new PendingApprovalRegistrationException("Pending event retryCount must not be negative");
        }
    }

    private static String requireRequestId(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        return requestId;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }

    private static String invoiceId(InvoiceEvent event) {
        return event == null || event.getInvoice() == null ? null : event.getInvoice().getId();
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

    private static <T> CompletionStage<T> failedStage(Throwable throwable) {
        CompletableFuture<T> future = new CompletableFuture<>();
        future.completeExceptionally(throwable);
        return future;
    }

    private enum Decision {
        APPROVE,
        REJECT
    }

    private enum DecisionState {
        PENDING,
        DECIDING,
        RESOLVED
    }

    private record PendingRecord(
            String requestId,
            String receivedTimestamp,
            InvoiceEvent internalEvent,
            PendingDeliverySettlement settlement,
            AtomicReference<DecisionState> state) {
        private PendingRecord(
                String requestId,
                String receivedTimestamp,
                InvoiceEvent internalEvent,
                PendingDeliverySettlement settlement) {
            this(requestId, receivedTimestamp, internalEvent, settlement, new AtomicReference<>(DecisionState.PENDING));
        }

        private PendingApprovalRequest toRequest(InvoiceEventJsonCodec jsonCodec) {
            return new PendingApprovalRequest(requestId, receivedTimestamp, internalEvent, jsonCodec);
        }
    }

    private static final class DecisionThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "approval-client-decision-" + sequence.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        }
    }
}
