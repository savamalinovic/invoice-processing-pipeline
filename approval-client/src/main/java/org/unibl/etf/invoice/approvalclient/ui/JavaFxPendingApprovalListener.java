package org.unibl.etf.invoice.approvalclient.ui;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.backend.PendingApprovalListener;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

public final class JavaFxPendingApprovalListener implements PendingApprovalListener {
    private static final Logger LOGGER = LoggerFactory.getLogger(JavaFxPendingApprovalListener.class);

    private final UiDispatcher dispatcher;
    private volatile Sink sink;

    public JavaFxPendingApprovalListener(UiDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
    }

    public void attach(Sink sink) {
        this.sink = Objects.requireNonNull(sink, "sink must not be null");
    }

    @Override
    public void onPendingApprovalAdded(PendingApprovalRequest request) {
        dispatch("added", request == null ? null : request.getRequestId(), () -> {
            Sink current = sink;
            if (current != null) {
                current.onPendingApprovalAdded(request);
            }
        });
    }

    @Override
    public void onPendingApprovalRemoved(String requestId) {
        dispatch("removed", requestId, () -> {
            Sink current = sink;
            if (current != null) {
                current.onPendingApprovalRemoved(requestId);
            }
        });
    }

    @Override
    public void onDecisionFailed(String requestId, String safeMessage) {
        dispatch("decisionFailed", requestId, () -> {
            Sink current = sink;
            if (current != null) {
                current.onDecisionFailed(requestId, safeMessage);
            }
        });
    }

    private void dispatch(String callback, String requestId, Runnable action) {
        try {
            dispatcher.dispatch(() -> {
                try {
                    action.run();
                    LOGGER.debug("Approval listener update dispatched callback={} requestId={}", callback, requestId);
                } catch (RuntimeException e) {
                    LOGGER.warn("Approval listener UI sink failure callback={} requestId={}", callback, requestId, e);
                }
            });
        } catch (RuntimeException e) {
            LOGGER.warn("Approval listener dispatch failure callback={} requestId={}", callback, requestId, e);
        }
    }

    public interface Sink {
        void onPendingApprovalAdded(PendingApprovalRequest request);

        void onPendingApprovalRemoved(String requestId);

        void onDecisionFailed(String requestId, String safeMessage);
    }
}
