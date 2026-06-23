package org.unibl.etf.invoice.approvalclient.ui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyListProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleListProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;

public final class ApprovalClientViewModel implements JavaFxPendingApprovalListener.Sink {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalClientViewModel.class);
    private static final Comparator<PendingApprovalRequest> REQUEST_ORDER =
            Comparator.comparing(ApprovalClientViewModel::receivedTimestamp)
                    .thenComparing(ApprovalClientViewModel::requestId);

    private final UiDispatcher dispatcher;
    private final ObservableList<PendingApprovalRequest> mutablePendingRequests = FXCollections.observableArrayList();
    private final SimpleListProperty<PendingApprovalRequest> pendingRequests =
            new SimpleListProperty<>(FXCollections.unmodifiableObservableList(mutablePendingRequests));
    private final ObjectProperty<PendingApprovalRequest> selectedRequest = new SimpleObjectProperty<>();
    private final StringProperty connectionStatus = new SimpleStringProperty("Disconnected");
    private final StringProperty operationStatus = new SimpleStringProperty("No backend connection.");
    private final IntegerProperty pendingCount = new SimpleIntegerProperty();
    private final BooleanProperty backendReady = new SimpleBooleanProperty(false);
    private final BooleanProperty startupInProgress = new SimpleBooleanProperty(false);
    private final BooleanProperty decisionInProgress = new SimpleBooleanProperty(false);
    private final BooleanProperty selectedRequestDeciding = new SimpleBooleanProperty(false);
    private final BooleanProperty acceptingDecisions = new SimpleBooleanProperty(false);
    private final Set<String> decidingRequestIds = new HashSet<>();

    public ApprovalClientViewModel(UiDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        pendingCount.bind(Bindings.size(mutablePendingRequests));
        selectedRequest.addListener((observable, oldValue, newValue) -> refreshSelectedDecisionState());
    }

    public ObservableList<PendingApprovalRequest> getPendingRequests() {
        return pendingRequests.get();
    }

    public ReadOnlyListProperty<PendingApprovalRequest> pendingRequestsProperty() {
        return pendingRequests;
    }

    public PendingApprovalRequest getSelectedRequest() {
        return selectedRequest.get();
    }

    public void setSelectedRequest(PendingApprovalRequest request) {
        selectedRequest.set(request);
    }

    public ReadOnlyObjectProperty<PendingApprovalRequest> selectedRequestProperty() {
        return selectedRequest;
    }

    public ReadOnlyStringProperty connectionStatusProperty() {
        return connectionStatus;
    }

    public ReadOnlyStringProperty operationStatusProperty() {
        return operationStatus;
    }

    public ReadOnlyIntegerProperty pendingCountProperty() {
        return pendingCount;
    }

    public ReadOnlyBooleanProperty backendReadyProperty() {
        return backendReady;
    }

    public boolean isBackendReady() {
        return backendReady.get();
    }

    public ReadOnlyBooleanProperty startupInProgressProperty() {
        return startupInProgress;
    }

    public ReadOnlyBooleanProperty decisionInProgressProperty() {
        return decisionInProgress;
    }

    public ReadOnlyBooleanProperty selectedRequestDecidingProperty() {
        return selectedRequestDeciding;
    }

    public ReadOnlyBooleanProperty acceptingDecisionsProperty() {
        return acceptingDecisions;
    }

    public boolean isAcceptingDecisions() {
        return acceptingDecisions.get();
    }

    public boolean isDecisionInProgress(String requestId) {
        return requestId != null && decidingRequestIds.contains(requestId);
    }

    public void markConnecting() {
        dispatcher.dispatch(() -> {
            startupInProgress.set(true);
            backendReady.set(false);
            acceptingDecisions.set(false);
            connectionStatus.set("Connecting to RabbitMQ...");
            operationStatus.set("Connecting to RabbitMQ...");
        });
    }

    public void markConnected(Collection<PendingApprovalRequest> snapshot) {
        dispatcher.dispatch(() -> {
            startupInProgress.set(false);
            backendReady.set(true);
            acceptingDecisions.set(true);
            connectionStatus.set("Connected / ready");
            operationStatus.set("Connected. Pending invoices are synchronized.");
            reconcileNow(snapshot);
        });
    }

    public void markStartupFailed(String safeMessage) {
        dispatcher.dispatch(() -> {
            startupInProgress.set(false);
            backendReady.set(false);
            acceptingDecisions.set(false);
            connectionStatus.set("Startup failed");
            operationStatus.set(safeMessage);
        });
    }

    public void markShuttingDown() {
        dispatcher.dispatch(() -> {
            startupInProgress.set(false);
            backendReady.set(false);
            acceptingDecisions.set(false);
            connectionStatus.set("Shutting down");
            operationStatus.set("Shutting down approval client.");
        });
    }

    public void markDisconnected() {
        dispatcher.dispatch(() -> {
            startupInProgress.set(false);
            backendReady.set(false);
            acceptingDecisions.set(false);
            connectionStatus.set("Disconnected");
            operationStatus.set("Backend disconnected.");
        });
    }

    public void setOperationStatus(String message) {
        dispatcher.dispatch(() -> operationStatus.set(safeText(message)));
    }

    public void reconcile(Collection<PendingApprovalRequest> snapshot) {
        dispatcher.dispatch(() -> reconcileNow(snapshot));
    }

    @Override
    public void onPendingApprovalAdded(PendingApprovalRequest request) {
        if (request == null) {
            return;
        }
        addOrUpdateNow(request);
        operationStatus.set("Pending invoice received.");
    }

    @Override
    public void onPendingApprovalRemoved(String requestId) {
        removeNow(requestId);
    }

    @Override
    public void onDecisionFailed(String requestId, String safeMessage) {
        finishDecisionNow(requestId);
        operationStatus.set(safeText(safeMessage));
    }

    public boolean tryBeginDecision(String requestId) {
        if (!backendReady.get() || !acceptingDecisions.get() || requestId == null || requestId.isBlank()) {
            return false;
        }
        if (!decidingRequestIds.add(requestId)) {
            return false;
        }
        refreshDecisionState();
        operationStatus.set("Submitting manual decision...");
        LOGGER.debug("UI decision state entered requestId={}", requestId);
        return true;
    }

    public void finishDecision(String requestId) {
        dispatcher.dispatch(() -> finishDecisionNow(requestId));
    }

    public void removeResolvedRequest(String requestId) {
        dispatcher.dispatch(() -> removeNow(requestId));
    }

    private void reconcileNow(Collection<PendingApprovalRequest> snapshot) {
        PendingApprovalRequest selected = selectedRequest.get();
        String selectedId = selected == null ? null : selected.getRequestId();
        Map<String, PendingApprovalRequest> byId = new HashMap<>();
        if (snapshot != null) {
            for (PendingApprovalRequest request : snapshot) {
                if (request != null) {
                    byId.put(request.getRequestId(), request);
                }
            }
        }
        List<PendingApprovalRequest> ordered = new ArrayList<>(byId.values());
        ordered.sort(REQUEST_ORDER);
        mutablePendingRequests.setAll(ordered);
        selectedRequest.set(findById(selectedId));
        if (selectedRequest.get() == null && !mutablePendingRequests.isEmpty()) {
            selectedRequest.set(mutablePendingRequests.getFirst());
        }
        decidingRequestIds.retainAll(byId.keySet());
        refreshDecisionState();
        LOGGER.debug("Pending approval list reconciled pendingCount={}", mutablePendingRequests.size());
    }

    private void addOrUpdateNow(PendingApprovalRequest request) {
        String selectedId = selectedRequest.get() == null ? null : selectedRequest.get().getRequestId();
        int existingIndex = indexOf(request.getRequestId());
        if (existingIndex >= 0) {
            mutablePendingRequests.set(existingIndex, request);
        } else {
            mutablePendingRequests.add(request);
        }
        mutablePendingRequests.sort(REQUEST_ORDER);
        selectedRequest.set(findById(selectedId));
        if (selectedRequest.get() == null) {
            selectedRequest.set(request);
        }
        refreshSelectedDecisionState();
    }

    private void removeNow(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            return;
        }
        int removedIndex = indexOf(requestId);
        if (removedIndex < 0) {
            LOGGER.warn("Listener update received for unknown request requestId={}", requestId);
            finishDecisionNow(requestId);
            return;
        }
        boolean removedSelection = selectedRequest.get() != null
                && requestId.equals(selectedRequest.get().getRequestId());
        mutablePendingRequests.remove(removedIndex);
        decidingRequestIds.remove(requestId);
        if (removedSelection) {
            selectedRequest.set(mutablePendingRequests.isEmpty()
                    ? null
                    : mutablePendingRequests.get(Math.min(removedIndex, mutablePendingRequests.size() - 1)));
        }
        refreshDecisionState();
    }

    private void finishDecisionNow(String requestId) {
        if (requestId != null) {
            decidingRequestIds.remove(requestId);
        }
        refreshDecisionState();
        LOGGER.debug("UI decision state cleared requestId={}", requestId);
    }

    private void refreshDecisionState() {
        decisionInProgress.set(!decidingRequestIds.isEmpty());
        refreshSelectedDecisionState();
    }

    private void refreshSelectedDecisionState() {
        PendingApprovalRequest selected = selectedRequest.get();
        selectedRequestDeciding.set(selected != null && decidingRequestIds.contains(selected.getRequestId()));
    }

    private PendingApprovalRequest findById(String requestId) {
        if (requestId == null) {
            return null;
        }
        for (PendingApprovalRequest request : mutablePendingRequests) {
            if (requestId.equals(request.getRequestId())) {
                return request;
            }
        }
        return null;
    }

    private int indexOf(String requestId) {
        for (int i = 0; i < mutablePendingRequests.size(); i++) {
            if (mutablePendingRequests.get(i).getRequestId().equals(requestId)) {
                return i;
            }
        }
        return -1;
    }

    private static String receivedTimestamp(PendingApprovalRequest request) {
        return request.getReceivedTimestamp();
    }

    private static String requestId(PendingApprovalRequest request) {
        return request.getRequestId();
    }

    private static String safeText(String message) {
        if (message == null || message.isBlank()) {
            return "No details available.";
        }
        return message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }
}
