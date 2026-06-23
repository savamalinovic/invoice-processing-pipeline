package org.unibl.etf.invoice.approvalclient.ui;

import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.backend.ApprovalClientOperations;
import org.unibl.etf.invoice.approvalclient.backend.ManualDecisionResult;
import org.unibl.etf.invoice.approvalclient.messaging.ManualDecisionPublishingException;
import org.unibl.etf.invoice.approvalclient.messaging.PendingDeliverySettlementException;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

public final class ApprovalDecisionCoordinator {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalDecisionCoordinator.class);

    private final ApprovalClientOperations backend;
    private final ApprovalClientViewModel viewModel;
    private final UiDispatcher dispatcher;
    private final int rejectionReasonMaxLength;
    private final Consumer<DecisionNotification> notificationSink;
    private final Runnable clearRejectionReason;

    public ApprovalDecisionCoordinator(
            ApprovalClientOperations backend,
            ApprovalClientViewModel viewModel,
            UiDispatcher dispatcher,
            int rejectionReasonMaxLength,
            Consumer<DecisionNotification> notificationSink,
            Runnable clearRejectionReason) {
        this.backend = Objects.requireNonNull(backend, "backend must not be null");
        this.viewModel = Objects.requireNonNull(viewModel, "viewModel must not be null");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        if (rejectionReasonMaxLength <= 0) {
            throw new IllegalArgumentException("rejectionReasonMaxLength must be greater than zero");
        }
        this.rejectionReasonMaxLength = rejectionReasonMaxLength;
        this.notificationSink = Objects.requireNonNull(notificationSink, "notificationSink must not be null");
        this.clearRejectionReason = Objects.requireNonNull(clearRejectionReason, "clearRejectionReason must not be null");
    }

    public boolean approveSelected() {
        PendingApprovalRequest selected = viewModel.getSelectedRequest();
        if (!canSubmit(selected)) {
            return false;
        }
        String requestId = selected.getRequestId();
        if (!viewModel.tryBeginDecision(requestId)) {
            notifyWarning("Decision already in progress", "A decision is already being processed for this invoice.");
            return false;
        }
        LOGGER.info("Manual approve action submitted requestId={} invoiceId={}", requestId, invoiceId(selected));
        CompletionStage<ManualDecisionResult> stage;
        try {
            stage = backend.approve(requestId);
        } catch (RuntimeException e) {
            handleSubmissionFailure(requestId, e);
            return false;
        }
        observeCompletion(requestId, stage, false);
        return true;
    }

    public boolean rejectSelected(String reason) {
        PendingApprovalRequest selected = viewModel.getSelectedRequest();
        if (!canSubmit(selected)) {
            return false;
        }
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.isBlank()) {
            viewModel.setOperationStatus("Manual rejection requires a nonblank reason.");
            notifyWarning("Invalid rejection reason", "Enter a rejection reason before rejecting the invoice.");
            return false;
        }
        if (trimmedReason.length() > rejectionReasonMaxLength) {
            viewModel.setOperationStatus("Rejection reason is longer than the configured maximum.");
            notifyWarning("Invalid rejection reason",
                    "The rejection reason is longer than the configured maximum of "
                            + rejectionReasonMaxLength + " characters.");
            return false;
        }

        String requestId = selected.getRequestId();
        if (!viewModel.tryBeginDecision(requestId)) {
            notifyWarning("Decision already in progress", "A decision is already being processed for this invoice.");
            return false;
        }
        LOGGER.info("Manual reject action submitted requestId={} invoiceId={} reasonLength={}",
                requestId,
                invoiceId(selected),
                trimmedReason.length());
        CompletionStage<ManualDecisionResult> stage;
        try {
            stage = backend.reject(requestId, trimmedReason);
        } catch (RuntimeException e) {
            handleSubmissionFailure(requestId, e);
            return false;
        }
        observeCompletion(requestId, stage, true);
        return true;
    }

    private boolean canSubmit(PendingApprovalRequest selected) {
        if (!viewModel.isBackendReady() || !viewModel.isAcceptingDecisions()) {
            viewModel.setOperationStatus("Approval backend is not ready.");
            notifyWarning("Backend unavailable", "The approval backend is not ready.");
            return false;
        }
        if (selected == null) {
            viewModel.setOperationStatus("Select a pending invoice first.");
            notifyWarning("No invoice selected", "Select a pending invoice before submitting a decision.");
            return false;
        }
        return true;
    }

    private void observeCompletion(
            String requestId,
            CompletionStage<ManualDecisionResult> stage,
            boolean clearReasonOnSuccess) {
        stage.whenComplete((result, throwable) -> dispatcher.dispatch(() -> {
            viewModel.finishDecision(requestId);
            if (throwable == null) {
                handleSuccess(result, clearReasonOnSuccess);
            } else {
                handleFailure(requestId, throwable);
            }
        }));
    }

    private void handleSuccess(ManualDecisionResult result, boolean clearReason) {
        String status = result.getResultingStatus().name();
        viewModel.removeResolvedRequest(result.getRequestId());
        viewModel.setOperationStatus("Decision completed: " + status + " for invoice " + result.getInvoiceId() + ".");
        if (clearReason) {
            clearRejectionReason.run();
        }
        LOGGER.info("Manual decision completed requestId={} invoiceId={} status={} outgoingMessageId={}",
                result.getRequestId(),
                result.getInvoiceId(),
                result.getResultingStatus(),
                result.getOutgoingMessageId());
    }

    private void handleFailure(String requestId, Throwable throwable) {
        Throwable cause = unwrap(throwable);
        DecisionNotification notification = userMessage(cause);
        viewModel.setOperationStatus(notification.message());
        notificationSink.accept(notification);
        LOGGER.warn("Manual decision failed requestId={} reason={}", requestId, safeMessage(cause));
    }

    private void handleSubmissionFailure(String requestId, RuntimeException e) {
        viewModel.finishDecision(requestId);
        DecisionNotification notification = userMessage(e);
        viewModel.setOperationStatus(notification.message());
        notificationSink.accept(notification);
    }

    private DecisionNotification userMessage(Throwable throwable) {
        if (isUncertainSettlement(throwable)) {
            return new DecisionNotification(
                    DecisionNotification.Severity.WARNING,
                    "Decision settlement uncertain",
                    "Decision was published, but confirmation of the original pending-message settlement is uncertain. "
                            + "The invoice may be delivered again.");
        }
        String message = safeMessage(throwable);
        if (throwable instanceof ManualDecisionPublishingException || message.contains("publication")) {
            return new DecisionNotification(
                    DecisionNotification.Severity.ERROR,
                    "Decision publication failed",
                    "Decision publication failed. The request remains pending so it can be retried.");
        }
        if (message.contains("Unknown pending approval request")) {
            return new DecisionNotification(
                    DecisionNotification.Severity.WARNING,
                    "Request no longer pending",
                    "The selected request is no longer pending.");
        }
        if (message.contains("already being decided")) {
            return new DecisionNotification(
                    DecisionNotification.Severity.WARNING,
                    "Decision already in progress",
                    "A decision is already being processed for this invoice.");
        }
        if (message.contains("saturated")) {
            return new DecisionNotification(
                    DecisionNotification.Severity.WARNING,
                    "Decision queue full",
                    "The manual-decision queue is full. Try again after the current work finishes.");
        }
        if (message.contains("closed")) {
            return new DecisionNotification(
                    DecisionNotification.Severity.ERROR,
                    "Backend unavailable",
                    "The approval backend is closed or unavailable.");
        }
        if (throwable instanceof IllegalArgumentException && message.toLowerCase().contains("reason")) {
            return new DecisionNotification(
                    DecisionNotification.Severity.WARNING,
                    "Invalid rejection reason",
                    "The rejection reason is invalid.");
        }
        return new DecisionNotification(
                DecisionNotification.Severity.ERROR,
                "Decision failed",
                "Decision failed. The request remains pending when the backend still owns it.");
    }

    private static boolean isUncertainSettlement(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof PendingDeliverySettlementException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.contains("publication succeeded but source ACK failed")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) {
            return throwable.getClass().getSimpleName();
        }
        return message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }

    private static String invoiceId(PendingApprovalRequest request) {
        if (request.getEvent().getInvoice() == null) {
            return null;
        }
        return request.getEvent().getInvoice().getId();
    }

    private void notifyWarning(String title, String message) {
        notificationSink.accept(new DecisionNotification(DecisionNotification.Severity.WARNING, title, message));
    }
}
