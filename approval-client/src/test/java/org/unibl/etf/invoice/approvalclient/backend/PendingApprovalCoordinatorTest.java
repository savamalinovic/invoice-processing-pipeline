package org.unibl.etf.invoice.approvalclient.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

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
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class PendingApprovalCoordinatorTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-23T11:00:00Z");

    @Test
    void validRegistrationAppearsInDetachedSnapshotAndListener() throws Exception {
        FakeListener listener = new FakeListener();
        PendingApprovalCoordinator coordinator = coordinator(new FakePublisher(), listener, 1, 10);
        InvoiceEvent event = pendingEvent("request-1");

        coordinator.register(event, new FakeSettlement());
        event.getInvoice().setId("MUTATED");
        listener.added.getFirst().getEvent().getInvoice().setId("GUI-MUTATED");

        List<PendingApprovalRequest> snapshot = coordinator.snapshot();

        assertEquals(1, snapshot.size());
        assertEquals("request-1", snapshot.getFirst().getRequestId());
        assertEquals(FIXED_INSTANT.toString(), snapshot.getFirst().getReceivedTimestamp());
        assertEquals("INV-request-1", snapshot.getFirst().getEvent().getInvoice().getId());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add(snapshot.getFirst()));
        assertFalse(snapshot.getFirst().toString().contains("client@example.com"));
    }

    @Test
    void approvePublishesBeforeAckAndRemovesRequest() throws Exception {
        FakePublisher publisher = new FakePublisher();
        FakeSettlement settlement = new FakeSettlement();
        PendingApprovalCoordinator coordinator = coordinator(publisher, new FakeListener(), 1, 10);
        coordinator.register(pendingEvent("request-1"), settlement);

        ManualDecisionResult result = coordinator.approve("request-1").toCompletableFuture().get(2, TimeUnit.SECONDS);

        assertEquals(InvoiceStatus.APPROVED, result.getResultingStatus());
        assertEquals(RabbitMqTopology.ROUTING_APPROVED, publisher.routingKeys.getFirst());
        assertEquals(1, settlement.acknowledgeCalls);
        assertEquals(0, settlement.ackCountWhenPublishStarted);
        assertTrue(coordinator.snapshot().isEmpty());
    }

    @Test
    void rejectPublishesRejectedThenAcknowledges() throws Exception {
        FakePublisher publisher = new FakePublisher();
        FakeSettlement settlement = new FakeSettlement();
        PendingApprovalCoordinator coordinator = coordinator(publisher, new FakeListener(), 1, 10);
        coordinator.register(pendingEvent("request-1"), settlement);

        ManualDecisionResult result = coordinator.reject("request-1", "  manual čć  ")
                .toCompletableFuture()
                .get(2, TimeUnit.SECONDS);

        assertEquals(InvoiceStatus.REJECTED, result.getResultingStatus());
        assertEquals(RabbitMqTopology.ROUTING_REJECTED, publisher.routingKeys.getFirst());
        assertEquals("MANUAL_REJECTED: manual čć", publisher.events.getFirst().getReason());
        assertEquals(1, settlement.acknowledgeCalls);
    }

    @Test
    void publicationFailureLeavesRequestPendingAndRetryCanSucceed() throws Exception {
        FakePublisher publisher = new FakePublisher();
        publisher.failNextPublish = true;
        FakeSettlement settlement = new FakeSettlement();
        FakeListener listener = new FakeListener();
        PendingApprovalCoordinator coordinator = coordinator(publisher, listener, 1, 10);
        coordinator.register(pendingEvent("request-1"), settlement);

        assertThrows(ExecutionFailure.class, () -> awaitFailure(coordinator.approve("request-1")));

        assertEquals(0, settlement.acknowledgeCalls);
        assertEquals(1, coordinator.snapshot().size());
        assertEquals(List.of("request-1"), listener.failed);

        ManualDecisionResult result = coordinator.approve("request-1").toCompletableFuture().get(2, TimeUnit.SECONDS);

        assertEquals(InvoiceStatus.APPROVED, result.getResultingStatus());
        assertEquals(1, settlement.acknowledgeCalls);
        assertTrue(coordinator.snapshot().isEmpty());
    }

    @Test
    void eventCreationFailureLeavesRequestPending() throws Exception {
        FakeSettlement settlement = new FakeSettlement();
        FakeListener listener = new FakeListener();
        PendingApprovalCoordinator coordinator = coordinator(new FakePublisher(), listener, 1, 10);
        coordinator.register(pendingEvent("request-1"), settlement);

        assertThrows(ExecutionFailure.class, () -> awaitFailure(coordinator.reject("request-1", " ")));

        assertEquals(0, settlement.acknowledgeCalls);
        assertEquals(1, coordinator.snapshot().size());
    }

    @Test
    void concurrentSecondDecisionFailsClearly() throws Exception {
        CountDownLatch publishStarted = new CountDownLatch(1);
        CountDownLatch releasePublish = new CountDownLatch(1);
        FakePublisher publisher = new FakePublisher(publishStarted, releasePublish);
        PendingApprovalCoordinator coordinator = coordinator(publisher, new FakeListener(), 1, 10);
        coordinator.register(pendingEvent("request-1"), new FakeSettlement());

        var first = coordinator.approve("request-1");
        assertTrue(publishStarted.await(2, TimeUnit.SECONDS));
        var second = coordinator.reject("request-1", "reason");

        assertThrows(ExecutionFailure.class, () -> awaitFailure(second));
        releasePublish.countDown();
        first.toCompletableFuture().get(2, TimeUnit.SECONDS);
    }

    @Test
    void unknownRequestAndExecutorSaturationFail() throws Exception {
        CountDownLatch publishStarted = new CountDownLatch(1);
        CountDownLatch releasePublish = new CountDownLatch(1);
        PendingApprovalCoordinator coordinator =
                coordinator(new FakePublisher(publishStarted, releasePublish), new FakeListener(), 1, 1);

        assertThrows(ExecutionFailure.class, () -> awaitFailure(coordinator.approve("missing")));
        coordinator.register(pendingEvent("request-1"), new FakeSettlement());
        coordinator.register(pendingEvent("request-2"), new FakeSettlement());
        coordinator.register(pendingEvent("request-3"), new FakeSettlement());

        var first = coordinator.approve("request-1");
        assertTrue(publishStarted.await(2, TimeUnit.SECONDS));
        var second = coordinator.approve("request-2");
        var third = coordinator.approve("request-3");

        assertThrows(ExecutionFailure.class, () -> awaitFailure(third));
        releasePublish.countDown();
        first.toCompletableFuture().get(2, TimeUnit.SECONDS);
        second.toCompletableFuture().get(2, TimeUnit.SECONDS);
    }

    @Test
    void listenerFailureDoesNotAlterDeliveryOutcome() throws Exception {
        FakeListener listener = new FakeListener();
        listener.throwOnCallbacks = true;
        FakeSettlement settlement = new FakeSettlement();
        PendingApprovalCoordinator coordinator = coordinator(new FakePublisher(), listener, 1, 10);

        coordinator.register(pendingEvent("request-1"), settlement);
        coordinator.approve("request-1").toCompletableFuture().get(2, TimeUnit.SECONDS);

        assertEquals(1, settlement.acknowledgeCalls);
    }

    @Test
    void publicationSuccessThenAckFailureIsUncertainAndRemoved() throws Exception {
        FakeSettlement settlement = new FakeSettlement();
        settlement.failAcknowledge = true;
        FakeListener listener = new FakeListener();
        PendingApprovalCoordinator coordinator = coordinator(new FakePublisher(), listener, 1, 10);
        coordinator.register(pendingEvent("request-1"), settlement);

        assertThrows(ExecutionFailure.class, () -> awaitFailure(coordinator.approve("request-1")));

        assertTrue(coordinator.snapshot().isEmpty());
        assertEquals(List.of("request-1"), listener.removed);
        assertEquals(List.of("request-1"), listener.failed);
    }

    @Test
    void closeDoesNotAckUnresolvedRequestsAndSnapshotIsOrdered() throws Exception {
        FakeSettlement second = new FakeSettlement();
        FakeSettlement first = new FakeSettlement();
        PendingApprovalCoordinator coordinator = coordinator(new FakePublisher(), new FakeListener(), 1, 10);
        coordinator.register(pendingEvent("b-request"), second);
        coordinator.register(pendingEvent("a-request"), first);

        List<String> ids = coordinator.snapshot().stream().map(PendingApprovalRequest::getRequestId).toList();
        coordinator.close();

        assertEquals(List.of("a-request", "b-request"), ids);
        assertEquals(0, first.acknowledgeCalls);
        assertEquals(0, second.acknowledgeCalls);
    }

    private static PendingApprovalCoordinator coordinator(
            ManualDecisionPublisher publisher,
            PendingApprovalListener listener,
            int workers,
            int capacity) {
        AtomicInteger ids = new AtomicInteger();
        return new PendingApprovalCoordinator(
                new ManualDecisionEventFactory(
                        Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                        () -> "outgoing-" + ids.incrementAndGet()),
                publisher,
                new InvoiceEventJsonCodec(),
                listener,
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                workers,
                capacity,
                100,
                1000);
    }

    private static void awaitFailure(CompletionStage<ManualDecisionResult> stage) {
        try {
            stage.toCompletableFuture().join();
        } catch (CompletionException e) {
            throw new ExecutionFailure(e);
        }
    }

    private static InvoiceEvent pendingEvent(String messageId) {
        return new InvoiceEvent(
                messageId,
                "2026-06-23T10:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice("INV-" + messageId),
                List.of(),
                ManualDecisionEventFactory.REASON_MANUAL_APPROVAL_REQUIRED,
                0);
    }

    private static Invoice invoice(String invoiceId) {
        return new Invoice(
                invoiceId,
                new Client("Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(new InvoiceItem("Item", new BigDecimal("2"), new BigDecimal("5.10"))),
                new BigDecimal("10.00"),
                RateSource.API);
    }

    private static final class FakePublisher implements ManualDecisionPublisher {
        private final List<String> routingKeys = new ArrayList<>();
        private final List<InvoiceEvent> events = new ArrayList<>();
        private final CountDownLatch publishStarted;
        private final CountDownLatch releasePublish;
        private boolean failNextPublish;

        private FakePublisher() {
            this(null, null);
        }

        private FakePublisher(CountDownLatch publishStarted, CountDownLatch releasePublish) {
            this.publishStarted = publishStarted;
            this.releasePublish = releasePublish;
        }

        @Override
        public void start() {
        }

        @Override
        public void publish(String routingKey, InvoiceEvent event) throws ManualDecisionPublishingException {
            routingKeys.add(routingKey);
            events.add(event);
            if (publishStarted != null) {
                publishStarted.countDown();
            }
            if (releasePublish != null) {
                try {
                    releasePublish.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ManualDecisionPublishingException("interrupted", e);
                }
            }
            if (failNextPublish) {
                failNextPublish = false;
                throw new ManualDecisionPublishingException("publication failed");
            }
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeSettlement implements PendingDeliverySettlement {
        private int acknowledgeCalls;
        private int rejectCalls;
        private int ackCountWhenPublishStarted;
        private boolean failAcknowledge;

        @Override
        public void acknowledge() throws PendingDeliverySettlementException {
            acknowledgeCalls++;
            if (failAcknowledge) {
                throw new PendingDeliverySettlementException("ack failed");
            }
        }

        @Override
        public void reject(boolean requeue) {
            rejectCalls++;
        }
    }

    private static final class FakeListener implements PendingApprovalListener {
        private final List<PendingApprovalRequest> added = new ArrayList<>();
        private final List<String> removed = new ArrayList<>();
        private final List<String> failed = new ArrayList<>();
        private boolean throwOnCallbacks;

        @Override
        public void onPendingApprovalAdded(PendingApprovalRequest request) {
            added.add(request);
            if (throwOnCallbacks) {
                throw new IllegalStateException("listener failed");
            }
        }

        @Override
        public void onPendingApprovalRemoved(String requestId) {
            removed.add(requestId);
            if (throwOnCallbacks) {
                throw new IllegalStateException("listener failed");
            }
        }

        @Override
        public void onDecisionFailed(String requestId, String safeMessage) {
            failed.add(requestId);
            if (throwOnCallbacks) {
                throw new IllegalStateException("listener failed");
            }
        }
    }

    private static final class ExecutionFailure extends RuntimeException {
        private ExecutionFailure(Throwable cause) {
            super(cause);
        }
    }
}
