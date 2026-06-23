package org.unibl.etf.invoice.approvalclient.backend;

import java.util.List;
import java.util.concurrent.CompletionStage;

import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

public interface ApprovalClientOperations extends AutoCloseable {
    void start() throws ApprovalClientBackendException;

    List<PendingApprovalRequest> pendingRequests();

    CompletionStage<ManualDecisionResult> approve(String requestId);

    CompletionStage<ManualDecisionResult> reject(String requestId, String reason);

    @Override
    void close();
}
