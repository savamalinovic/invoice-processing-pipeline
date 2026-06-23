package org.unibl.etf.invoice.approvalclient.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

class ApprovalClientViewModelTest {
    private final UiDispatcher direct = Runnable::run;

    @Test
    void initialStateIsEmptyAndNotReady() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);

        assertTrue(viewModel.getPendingRequests().isEmpty());
        assertEquals(0, viewModel.pendingCountProperty().get());
        assertFalse(viewModel.isBackendReady());
        assertFalse(viewModel.isAcceptingDecisions());
        assertNull(viewModel.getSelectedRequest());
    }

    @Test
    void snapshotReconciliationOrdersDeduplicatesAndUpdatesPendingCount() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        PendingApprovalRequest later = ApprovalClientUiTestFixtures.request("b", "2026-06-23T12:00:00Z");
        PendingApprovalRequest earlier = ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z");
        PendingApprovalRequest duplicate = ApprovalClientUiTestFixtures.request("a", "2026-06-23T10:00:00Z");

        viewModel.markConnected(List.of(later, earlier, duplicate));

        assertEquals(List.of("a", "b"), viewModel.getPendingRequests().stream()
                .map(PendingApprovalRequest::getRequestId)
                .toList());
        assertEquals(2, viewModel.pendingCountProperty().get());
        assertEquals("a", viewModel.getSelectedRequest().getRequestId());
    }

    @Test
    void listenerAddDoesNotDuplicateAndRemoveAdvancesSelection() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        PendingApprovalRequest first = ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z");
        PendingApprovalRequest second = ApprovalClientUiTestFixtures.request("b", "2026-06-23T12:00:00Z");
        viewModel.markConnected(List.of(first, second));
        viewModel.setSelectedRequest(first);

        viewModel.onPendingApprovalAdded(ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z"));
        viewModel.onPendingApprovalRemoved("a");

        assertEquals(1, viewModel.pendingCountProperty().get());
        assertEquals("b", viewModel.getSelectedRequest().getRequestId());
    }

    @Test
    void selectedRemovalClearsWhenNoNextRequestExists() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        PendingApprovalRequest request = ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z");
        viewModel.markConnected(List.of(request));
        viewModel.setSelectedRequest(request);

        viewModel.onPendingApprovalRemoved("a");

        assertTrue(viewModel.getPendingRequests().isEmpty());
        assertNull(viewModel.getSelectedRequest());
    }

    @Test
    void decisionFailureClearsBusyStateAndShowsSafeStatus() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        PendingApprovalRequest request = ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z");
        viewModel.markConnected(List.of(request));

        assertTrue(viewModel.tryBeginDecision("a"));
        viewModel.onDecisionFailed("a", "Decision publication failed");

        assertFalse(viewModel.decisionInProgressProperty().get());
        assertEquals("Decision publication failed", viewModel.operationStatusProperty().get());
    }

    @Test
    void shutdownPreventsFurtherDecisionStarts() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        PendingApprovalRequest request = ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z");
        viewModel.markConnected(List.of(request));

        viewModel.markShuttingDown();

        assertFalse(viewModel.tryBeginDecision("a"));
        assertFalse(viewModel.isAcceptingDecisions());
    }

    @Test
    void selectionCanBePreservedAcrossSnapshotReconciliation() {
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(direct);
        PendingApprovalRequest first = ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z");
        PendingApprovalRequest second = ApprovalClientUiTestFixtures.request("b", "2026-06-23T12:00:00Z");
        viewModel.markConnected(List.of(first, second));
        viewModel.setSelectedRequest(second);

        viewModel.reconcile(List.of(second, first));

        assertSame(second, viewModel.getSelectedRequest());
    }
}
