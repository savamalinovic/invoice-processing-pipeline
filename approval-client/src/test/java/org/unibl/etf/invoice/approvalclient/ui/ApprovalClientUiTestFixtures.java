package org.unibl.etf.invoice.approvalclient.ui;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import org.unibl.etf.invoice.approvalclient.backend.ApprovalClientBackendException;
import org.unibl.etf.invoice.approvalclient.backend.ApprovalClientOperations;
import org.unibl.etf.invoice.approvalclient.backend.ManualDecisionResult;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

final class ApprovalClientUiTestFixtures {
    private static final InvoiceEventJsonCodec JSON_CODEC = new InvoiceEventJsonCodec();

    private ApprovalClientUiTestFixtures() {
    }

    static PendingApprovalRequest request(String requestId, String receivedTimestamp) {
        return new PendingApprovalRequest(requestId, receivedTimestamp, event(requestId), JSON_CODEC);
    }

    static InvoiceEvent event(String requestId) {
        return new InvoiceEvent(
                requestId,
                "2026-06-23T10:00:00Z",
                InvoiceStatus.PENDING_APPROVAL,
                invoice("INV-" + requestId),
                List.of(),
                "MANUAL_APPROVAL_REQUIRED",
                1);
    }

    static ManualDecisionResult approved(String requestId) {
        return new ManualDecisionResult(
                requestId,
                "INV-" + requestId,
                InvoiceStatus.APPROVED,
                "out-" + requestId,
                "2026-06-23T12:00:00Z");
    }

    static ManualDecisionResult rejected(String requestId) {
        return new ManualDecisionResult(
                requestId,
                "INV-" + requestId,
                InvoiceStatus.REJECTED,
                "out-" + requestId,
                "2026-06-23T12:00:00Z");
    }

    static Invoice invoice(String invoiceId) {
        return new Invoice(
                invoiceId,
                new Client("Client " + invoiceId, "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(new InvoiceItem("Service", new BigDecimal("2"), new BigDecimal("5.25"))),
                new BigDecimal("10.50"),
                RateSource.API);
    }

    static final class FakeBackend implements ApprovalClientOperations {
        final List<String> approvedRequestIds = new ArrayList<>();
        final List<String> rejectedRequestIds = new ArrayList<>();
        final List<String> rejectionReasons = new ArrayList<>();
        CompletionStage<ManualDecisionResult> nextApprove = CompletableFuture.completedFuture(approved("request-1"));
        CompletionStage<ManualDecisionResult> nextReject = CompletableFuture.completedFuture(rejected("request-1"));

        @Override
        public void start() throws ApprovalClientBackendException {
        }

        @Override
        public List<PendingApprovalRequest> pendingRequests() {
            return List.of();
        }

        @Override
        public CompletionStage<ManualDecisionResult> approve(String requestId) {
            approvedRequestIds.add(requestId);
            return nextApprove;
        }

        @Override
        public CompletionStage<ManualDecisionResult> reject(String requestId, String reason) {
            rejectedRequestIds.add(requestId);
            rejectionReasons.add(reason);
            return nextReject;
        }

        @Override
        public void close() {
        }
    }

    static final class RecordingDispatcher implements UiDispatcher {
        private final List<Runnable> actions = new ArrayList<>();

        @Override
        public void dispatch(Runnable action) {
            actions.add(action);
        }

        int queuedCount() {
            return actions.size();
        }

        void flush() {
            while (!actions.isEmpty()) {
                Runnable action = actions.removeFirst();
                action.run();
            }
        }
    }
}
