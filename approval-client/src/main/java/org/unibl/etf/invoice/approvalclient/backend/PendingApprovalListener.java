package org.unibl.etf.invoice.approvalclient.backend;

import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

/**
 * Backend callbacks are invoked on approval-client backend threads, not on the JavaFX Application Thread.
 * A future JavaFX GUI must bridge these callbacks with Platform.runLater before touching UI state.
 */
public interface PendingApprovalListener {
    PendingApprovalListener NO_OP = new PendingApprovalListener() {
    };

    default void onPendingApprovalAdded(PendingApprovalRequest request) {
    }

    default void onPendingApprovalRemoved(String requestId) {
    }

    default void onDecisionFailed(String requestId, String safeMessage) {
    }
}
