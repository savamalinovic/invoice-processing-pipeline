package org.unibl.etf.invoice.approvalclient.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

class JavaFxPendingApprovalListenerTest {
    @Test
    void callbacksAreDispatchedToAttachedSink() {
        ApprovalClientUiTestFixtures.RecordingDispatcher dispatcher =
                new ApprovalClientUiTestFixtures.RecordingDispatcher();
        JavaFxPendingApprovalListener listener = new JavaFxPendingApprovalListener(dispatcher);
        RecordingSink sink = new RecordingSink();
        listener.attach(sink);

        listener.onPendingApprovalAdded(ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z"));
        listener.onPendingApprovalRemoved("a");
        listener.onDecisionFailed("a", "failed");

        assertEquals(3, dispatcher.queuedCount());
        dispatcher.flush();

        assertEquals(List.of("added:a", "removed:a", "failed:a:failed"), sink.events);
    }

    @Test
    void callbackBeforeAttachmentIsTolerated() {
        ApprovalClientUiTestFixtures.RecordingDispatcher dispatcher =
                new ApprovalClientUiTestFixtures.RecordingDispatcher();
        JavaFxPendingApprovalListener listener = new JavaFxPendingApprovalListener(dispatcher);

        listener.onPendingApprovalAdded(ApprovalClientUiTestFixtures.request("a", "2026-06-23T11:00:00Z"));

        assertDoesNotThrow(dispatcher::flush);
    }

    @Test
    void sinkExceptionDoesNotEscapeToBackendCallback() {
        JavaFxPendingApprovalListener listener = new JavaFxPendingApprovalListener(Runnable::run);
        listener.attach(new ThrowingSink());

        assertDoesNotThrow(() -> listener.onPendingApprovalRemoved("a"));
    }

    @Test
    void dispatchExceptionDoesNotEscapeToBackendCallback() {
        JavaFxPendingApprovalListener listener = new JavaFxPendingApprovalListener(action -> {
            throw new IllegalStateException("dispatcher stopped");
        });

        assertDoesNotThrow(() -> listener.onDecisionFailed("a", "failed"));
        assertTrue(true);
    }

    private static final class RecordingSink implements JavaFxPendingApprovalListener.Sink {
        private final List<String> events = new ArrayList<>();

        @Override
        public void onPendingApprovalAdded(PendingApprovalRequest request) {
            events.add("added:" + request.getRequestId());
        }

        @Override
        public void onPendingApprovalRemoved(String requestId) {
            events.add("removed:" + requestId);
        }

        @Override
        public void onDecisionFailed(String requestId, String safeMessage) {
            events.add("failed:" + requestId + ":" + safeMessage);
        }
    }

    private static final class ThrowingSink implements JavaFxPendingApprovalListener.Sink {
        @Override
        public void onPendingApprovalAdded(PendingApprovalRequest request) {
            throw new IllegalStateException("boom");
        }

        @Override
        public void onPendingApprovalRemoved(String requestId) {
            throw new IllegalStateException("boom");
        }

        @Override
        public void onDecisionFailed(String requestId, String safeMessage) {
            throw new IllegalStateException("boom");
        }
    }
}
