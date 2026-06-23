package org.unibl.etf.invoice.approvalclient.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.approvalclient.messaging.ManualDecisionPublishingException;

class ApprovalDecisionCoordinatorTest {
    private final UiDispatcher direct = Runnable::run;

    @Test
    void approveSubmitsSelectedRequestId() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        ApprovalDecisionCoordinator coordinator = coordinator(backend, viewModel, direct, new ArrayList<>(), () -> {
        });

        assertTrue(coordinator.approveSelected());

        assertEquals(List.of("request-1"), backend.approvedRequestIds);
        assertFalse(viewModel.decisionInProgressProperty().get());
    }

    @Test
    void rejectSubmitsTrimmedReason() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        ApprovalDecisionCoordinator coordinator = coordinator(backend, viewModel, direct, new ArrayList<>(), () -> {
        });

        assertTrue(coordinator.rejectSelected("  too expensive  "));

        assertEquals(List.of("request-1"), backend.rejectedRequestIds);
        assertEquals(List.of("too expensive"), backend.rejectionReasons);
    }

    @Test
    void blankAndOversizedRejectionReasonsAreRejectedLocally() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        List<DecisionNotification> notifications = new ArrayList<>();
        ApprovalDecisionCoordinator coordinator = coordinator(backend, viewModel, direct, notifications, () -> {
        });

        assertFalse(coordinator.rejectSelected("   "));
        assertFalse(coordinator.rejectSelected("x".repeat(51)));

        assertTrue(backend.rejectedRequestIds.isEmpty());
        assertEquals(2, notifications.size());
    }

    @Test
    void noSelectedRequestPreventsSubmission() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        viewModel.markConnected(List.of());
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        List<DecisionNotification> notifications = new ArrayList<>();

        assertFalse(coordinator(backend, viewModel, direct, notifications, () -> {
        }).approveSelected());

        assertTrue(backend.approvedRequestIds.isEmpty());
        assertEquals("No invoice selected", notifications.getFirst().title());
    }

    @Test
    void decisionStaysBusyUntilCompletionCallbackIsDispatched() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        CompletableFuture<org.unibl.etf.invoice.approvalclient.backend.ManualDecisionResult> future =
                new CompletableFuture<>();
        backend.nextApprove = future;
        ApprovalClientUiTestFixtures.RecordingDispatcher dispatcher =
                new ApprovalClientUiTestFixtures.RecordingDispatcher();
        ApprovalDecisionCoordinator coordinator = coordinator(backend, viewModel, dispatcher, new ArrayList<>(), () -> {
        });

        assertTrue(coordinator.approveSelected());
        assertTrue(viewModel.decisionInProgressProperty().get());

        future.complete(ApprovalClientUiTestFixtures.approved("request-1"));
        assertTrue(viewModel.decisionInProgressProperty().get());
        dispatcher.flush();

        assertFalse(viewModel.decisionInProgressProperty().get());
        assertTrue(viewModel.getPendingRequests().isEmpty());
    }

    @Test
    void concurrentSecondDecisionForSameRequestIsPrevented() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        backend.nextApprove = new CompletableFuture<>();
        List<DecisionNotification> notifications = new ArrayList<>();
        ApprovalDecisionCoordinator coordinator = coordinator(backend, viewModel, direct, notifications, () -> {
        });

        assertTrue(coordinator.approveSelected());
        assertFalse(coordinator.rejectSelected("reason"));

        assertEquals(List.of("request-1"), backend.approvedRequestIds);
        assertTrue(backend.rejectedRequestIds.isEmpty());
    }

    @Test
    void failedDecisionClearsBusyStateAndLeavesRequestVisible() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        CompletableFuture<org.unibl.etf.invoice.approvalclient.backend.ManualDecisionResult> failed =
                new CompletableFuture<>();
        failed.completeExceptionally(new ManualDecisionPublishingException("mandatory return"));
        backend.nextApprove = failed;
        List<DecisionNotification> notifications = new ArrayList<>();

        assertTrue(coordinator(backend, viewModel, direct, notifications, () -> {
        }).approveSelected());

        assertFalse(viewModel.decisionInProgressProperty().get());
        assertEquals(1, viewModel.getPendingRequests().size());
        assertEquals("Decision publication failed", notifications.getFirst().title());
    }

    @Test
    void uncertainSettlementUsesDistinctWarning() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        CompletableFuture<org.unibl.etf.invoice.approvalclient.backend.ManualDecisionResult> failed =
                new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException(
                "Manual decision publication succeeded but source ACK failed; outcome is uncertain"));
        backend.nextApprove = failed;
        List<DecisionNotification> notifications = new ArrayList<>();

        assertTrue(coordinator(backend, viewModel, direct, notifications, () -> {
        }).approveSelected());

        assertEquals("Decision settlement uncertain", notifications.getFirst().title());
        assertTrue(notifications.getFirst().message().contains("may be delivered again"));
    }

    @Test
    void successfulRejectionClearsReason() {
        ApprovalClientViewModel viewModel = readyViewModel();
        ApprovalClientUiTestFixtures.FakeBackend backend = new ApprovalClientUiTestFixtures.FakeBackend();
        final int[] clears = {0};

        assertTrue(coordinator(backend, viewModel, direct, new ArrayList<>(), () -> clears[0]++)
                .rejectSelected("reason"));

        assertEquals(1, clears[0]);
    }

    private ApprovalClientViewModel readyViewModel() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        viewModel.markConnected(List.of(ApprovalClientUiTestFixtures.request("request-1", "2026-06-23T11:00:00Z")));
        return viewModel;
    }

    private ApprovalDecisionCoordinator coordinator(
            ApprovalClientUiTestFixtures.FakeBackend backend,
            ApprovalClientViewModel viewModel,
            UiDispatcher dispatcher,
            List<DecisionNotification> notifications,
            Runnable clearReason) {
        return new ApprovalDecisionCoordinator(backend, viewModel, dispatcher, 50, notifications::add, clearReason);
    }
}
