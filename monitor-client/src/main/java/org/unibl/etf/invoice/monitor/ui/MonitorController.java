package org.unibl.etf.invoice.monitor.ui;

import java.math.BigDecimal;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MonitorController {
    private static final Logger LOGGER = LoggerFactory.getLogger(MonitorController.class);
    private static final String MISSING = "-";

    @FXML private Label connectionStatusLabel;
    @FXML private Label endpointLabel;
    @FXML private Label receivedCountLabel;
    @FXML private Label displayedCountLabel;
    @FXML private Label duplicateCountLabel;
    @FXML private Label malformedCountLabel;
    @FXML private Label operationStatusLabel;
    @FXML private TableView<MonitorNotificationRow> notificationTable;
    @FXML private TableColumn<MonitorNotificationRow, String> invoiceIdColumn;
    @FXML private TableColumn<MonitorNotificationRow, String> clientNameColumn;
    @FXML private TableColumn<MonitorNotificationRow, String> totalBamColumn;
    @FXML private TableColumn<MonitorNotificationRow, String> statusColumn;
    @FXML private TableColumn<MonitorNotificationRow, String> notificationTimestampColumn;
    @FXML private TableColumn<MonitorNotificationRow, String> receivedAtColumn;
    @FXML private Button clearButton;

    private MonitorViewModel viewModel;
    private boolean shuttingDown;

    @FXML
    private void initialize() {
        configureTable();
        notificationTable.setPlaceholder(new Label("Waiting for approved invoice notifications"));
    }

    public void setViewModel(MonitorViewModel viewModel) {
        this.viewModel = viewModel;
        notificationTable.setItems(viewModel.getRows());
        connectionStatusLabel.textProperty().bind(viewModel.connectionStatusProperty());
        endpointLabel.textProperty().bind(Bindings.concat("Endpoint: ", viewModel.endpointDescriptionProperty()));
        receivedCountLabel.textProperty().bind(Bindings.concat("Received: ", viewModel.totalReceivedCountProperty()));
        displayedCountLabel.textProperty().bind(Bindings.concat("Displayed: ", viewModel.displayedCountProperty()));
        duplicateCountLabel.textProperty().bind(Bindings.concat("Duplicates: ", viewModel.duplicateCountProperty()));
        malformedCountLabel.textProperty().bind(Bindings.concat("Malformed: ", viewModel.malformedCountProperty()));
        operationStatusLabel.textProperty().bind(viewModel.operationStatusProperty());
        viewModel.connectionStatusProperty().addListener((observable, oldValue, newValue) -> updateStatusStyle(newValue));
        updateStatusStyle(viewModel.connectionStatusProperty().get());
    }

    public JavaFxApprovedNotificationListener.Sink listenerSink() {
        return viewModel;
    }

    public void onStartupFailed(String safeMessage) {
        if (viewModel != null) {
            viewModel.markStartupFailed(safeMessage);
        }
        showError("Startup failed", safeMessage);
    }

    public void beginShutdown() {
        if (shuttingDown) {
            return;
        }
        shuttingDown = true;
        if (viewModel != null) {
            viewModel.markShuttingDown();
        }
    }

    @FXML
    private void clearTable() {
        if (viewModel != null) {
            viewModel.clearRows();
        }
    }

    private void configureTable() {
        invoiceIdColumn.setCellValueFactory(cell -> text(cell.getValue().getInvoiceId()));
        clientNameColumn.setCellValueFactory(cell -> text(cell.getValue().getClientName()));
        totalBamColumn.setCellValueFactory(cell -> text(formatMoney(cell.getValue().getTotalBam())));
        statusColumn.setCellValueFactory(cell -> text(cell.getValue().getStatus().name()));
        statusColumn.setCellFactory(column -> new ApprovedStatusCell());
        notificationTimestampColumn.setCellValueFactory(cell -> text(cell.getValue().getNotificationTimestamp()));
        receivedAtColumn.setCellValueFactory(cell -> text(cell.getValue().getReceivedAt()));
        LOGGER.debug("Monitor table columns configured");
    }

    private void updateStatusStyle(String status) {
        connectionStatusLabel.getStyleClass().removeAll("status-listening", "status-stopped", "status-error");
        String normalized = status == null ? "" : status.toLowerCase();
        if (normalized.contains("listening")) {
            connectionStatusLabel.getStyleClass().add("status-listening");
        } else if (normalized.contains("failed")) {
            connectionStatusLabel.getStyleClass().add("status-error");
        } else {
            connectionStatusLabel.getStyleClass().add("status-stopped");
        }
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setContentText(message == null || message.isBlank() ? "No details available." : message);
        alert.show();
    }

    private static ReadOnlyStringWrapper text(String value) {
        return new ReadOnlyStringWrapper(value == null || value.isBlank() ? MISSING : value);
    }

    private static String formatMoney(BigDecimal value) {
        return value == null ? MISSING : value.toPlainString();
    }

    private static final class ApprovedStatusCell extends TableCell<MonitorNotificationRow, String> {
        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            getStyleClass().remove("approved-status-cell");
            if (empty || item == null) {
                setText(null);
                return;
            }
            setText(item);
            if ("APPROVED".equals(item)) {
                getStyleClass().add("approved-status-cell");
            }
        }
    }
}
