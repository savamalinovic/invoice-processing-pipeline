package org.unibl.etf.invoice.approvalclient.ui;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.List;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.backend.ApprovalClientOperations;
import org.unibl.etf.invoice.approvalclient.config.ApprovalClientConfig;
import org.unibl.etf.invoice.approvalclient.model.PendingApprovalRequest;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;

public final class ApprovalClientController {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalClientController.class);
    private static final String EMPTY = "";
    private static final String MISSING = "-";
    private static final DecimalFormat MONEY_FORMAT = new DecimalFormat("#,##0.00");
    private static final DecimalFormat NUMBER_FORMAT = new DecimalFormat("#,##0.####");

    @FXML private Label connectionStatusLabel;
    @FXML private Label pendingCountLabel;
    @FXML private Label operationStatusLabel;
    @FXML private Label validationMessageLabel;
    @FXML private Label reasonCountLabel;
    @FXML private Label emptySelectionLabel;
    @FXML private ProgressIndicator progressIndicator;
    @FXML private SplitPane mainSplitPane;
    @FXML private TableView<PendingApprovalRequest> pendingTable;
    @FXML private TableColumn<PendingApprovalRequest, String> invoiceIdColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> clientNameColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> jibColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> issueDateColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> currencyColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> totalBamColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> rateSourceColumn;
    @FXML private TableColumn<PendingApprovalRequest, String> receivedColumn;
    @FXML private Label invoiceIdValue;
    @FXML private Label issueDateValue;
    @FXML private Label currencyValue;
    @FXML private Label totalBamValue;
    @FXML private Label rateSourceValue;
    @FXML private Label currentStatusValue;
    @FXML private Label retryCountValue;
    @FXML private Label receivedTimestampValue;
    @FXML private Label clientNameValue;
    @FXML private Label clientJibValue;
    @FXML private Label clientAddressValue;
    @FXML private Label clientEmailValue;
    @FXML private TableView<InvoiceItemRow> itemsTable;
    @FXML private TableColumn<InvoiceItemRow, String> itemDescriptionColumn;
    @FXML private TableColumn<InvoiceItemRow, String> itemQuantityColumn;
    @FXML private TableColumn<InvoiceItemRow, String> itemUnitPriceColumn;
    @FXML private TableColumn<InvoiceItemRow, String> itemLineTotalColumn;
    @FXML private TextArea rejectionReasonTextArea;
    @FXML private Button approveButton;
    @FXML private Button rejectButton;

    private ApprovalClientViewModel viewModel;
    private UiDispatcher dispatcher;
    private ApprovalDecisionCoordinator decisionCoordinator;
    private int rejectionReasonMaxLength = 1;
    private boolean shuttingDown;

    @FXML
    private void initialize() {
        configurePendingTable();
        configureItemsTable();
        pendingTable.setPlaceholder(new Label("No pending invoices"));
        itemsTable.setPlaceholder(new Label("No invoice items"));
        mainSplitPane.setDividerPositions(0.48);
        rejectionReasonTextArea.textProperty().addListener((observable, oldValue, newValue) -> updateDecisionControls());
    }

    public void setViewModel(ApprovalClientViewModel viewModel) {
        this.viewModel = viewModel;
        this.dispatcher = action -> action.run();
        pendingTable.setItems(viewModel.getPendingRequests());
        connectionStatusLabel.textProperty().bind(viewModel.connectionStatusProperty());
        operationStatusLabel.textProperty().bind(viewModel.operationStatusProperty());
        pendingCountLabel.textProperty().bind(Bindings.concat("Pending: ", viewModel.pendingCountProperty()));
        progressIndicator.visibleProperty().bind(
                viewModel.startupInProgressProperty().or(viewModel.decisionInProgressProperty()));
        progressIndicator.managedProperty().bind(progressIndicator.visibleProperty());
        pendingTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, newValue) -> {
            LOGGER.debug("Approval GUI selection changed requestId={}", newValue == null ? null : newValue.getRequestId());
            viewModel.setSelectedRequest(newValue);
            showRequest(newValue);
            updateDecisionControls();
        });
        viewModel.selectedRequestProperty().addListener((observable, oldValue, newValue) -> {
            if (pendingTable.getSelectionModel().getSelectedItem() != newValue) {
                pendingTable.getSelectionModel().select(newValue);
            }
            showRequest(newValue);
            updateDecisionControls();
        });
        viewModel.backendReadyProperty().addListener((observable, oldValue, newValue) -> updateDecisionControls());
        viewModel.acceptingDecisionsProperty().addListener((observable, oldValue, newValue) -> updateDecisionControls());
        viewModel.selectedRequestDecidingProperty().addListener((observable, oldValue, newValue) -> updateDecisionControls());
        viewModel.decisionInProgressProperty().addListener((observable, oldValue, newValue) -> updateDecisionControls());
        showRequest(null);
        updateDecisionControls();
    }

    public JavaFxPendingApprovalListener.Sink listenerSink() {
        return viewModel;
    }

    public void onBackendReady(
            ApprovalClientOperations backend,
            ApprovalClientConfig config,
            List<PendingApprovalRequest> initialSnapshot) {
        this.rejectionReasonMaxLength = config.getRejectionReasonMaxLength();
        this.dispatcher = new JavaFxUiDispatcher();
        this.decisionCoordinator = new ApprovalDecisionCoordinator(
                backend,
                viewModel,
                dispatcher,
                rejectionReasonMaxLength,
                this::showNotification,
                () -> rejectionReasonTextArea.clear());
        viewModel.markConnected(initialSnapshot);
        updateReasonValidation();
        updateDecisionControls();
    }

    public void onBackendStartupFailed(String safeMessage) {
        viewModel.markStartupFailed(safeMessage);
        showNotification(new DecisionNotification(
                DecisionNotification.Severity.ERROR,
                "Startup failed",
                safeMessage));
        updateDecisionControls();
    }

    public void beginShutdown() {
        if (shuttingDown) {
            return;
        }
        shuttingDown = true;
        if (viewModel != null) {
            viewModel.markShuttingDown();
        }
        updateDecisionControls();
    }

    @FXML
    private void approveSelected() {
        if (decisionCoordinator != null) {
            decisionCoordinator.approveSelected();
        }
        updateDecisionControls();
    }

    @FXML
    private void rejectSelected() {
        updateReasonValidation();
        if (decisionCoordinator != null) {
            decisionCoordinator.rejectSelected(rejectionReasonTextArea.getText());
        }
        updateDecisionControls();
    }

    private void configurePendingTable() {
        invoiceIdColumn.setCellValueFactory(cell -> text(invoice(cell.getValue()).getId()));
        clientNameColumn.setCellValueFactory(cell -> text(client(invoice(cell.getValue())).getName()));
        jibColumn.setCellValueFactory(cell -> text(client(invoice(cell.getValue())).getJib()));
        issueDateColumn.setCellValueFactory(cell -> text(formatDate(invoice(cell.getValue()).getDate())));
        currencyColumn.setCellValueFactory(cell -> text(invoice(cell.getValue()).getCurrency()));
        totalBamColumn.setCellValueFactory(cell -> text(formatMoney(invoice(cell.getValue()).getTotalBam())));
        rateSourceColumn.setCellValueFactory(cell -> text(enumText(invoice(cell.getValue()).getRateSource())));
        receivedColumn.setCellValueFactory(cell -> text(cell.getValue().getReceivedTimestamp()));
    }

    private void configureItemsTable() {
        itemDescriptionColumn.setCellValueFactory(cell -> text(cell.getValue().description()));
        itemQuantityColumn.setCellValueFactory(cell -> text(formatNumber(cell.getValue().quantity())));
        itemUnitPriceColumn.setCellValueFactory(cell -> text(formatMoney(cell.getValue().unitPrice())));
        itemLineTotalColumn.setCellValueFactory(cell -> text(formatMoney(cell.getValue().lineTotal())));
    }

    private void showRequest(PendingApprovalRequest request) {
        boolean selected = request != null;
        emptySelectionLabel.setVisible(!selected);
        emptySelectionLabel.setManaged(!selected);
        if (!selected) {
            setDetailsEmpty();
            itemsTable.setItems(FXCollections.emptyObservableList());
            return;
        }
        InvoiceEvent event = request.getEvent();
        Invoice invoice = invoice(request);
        Client client = client(invoice);
        invoiceIdValue.setText(display(invoice.getId()));
        issueDateValue.setText(formatDate(invoice.getDate()));
        currencyValue.setText(display(invoice.getCurrency()));
        totalBamValue.setText(formatMoney(invoice.getTotalBam()));
        rateSourceValue.setText(enumText(invoice.getRateSource()));
        currentStatusValue.setText(enumText(event.getStatus()));
        retryCountValue.setText(Integer.toString(event.getRetryCount()));
        receivedTimestampValue.setText(display(request.getReceivedTimestamp()));
        clientNameValue.setText(display(client.getName()));
        clientJibValue.setText(display(client.getJib()));
        clientAddressValue.setText(MISSING);
        clientEmailValue.setText(display(client.getEmail()));
        itemsTable.setItems(FXCollections.observableArrayList(itemRows(invoice.getItems())));
    }

    private void setDetailsEmpty() {
        invoiceIdValue.setText(EMPTY);
        issueDateValue.setText(EMPTY);
        currencyValue.setText(EMPTY);
        totalBamValue.setText(EMPTY);
        rateSourceValue.setText(EMPTY);
        currentStatusValue.setText(EMPTY);
        retryCountValue.setText(EMPTY);
        receivedTimestampValue.setText(EMPTY);
        clientNameValue.setText(EMPTY);
        clientJibValue.setText(EMPTY);
        clientAddressValue.setText(EMPTY);
        clientEmailValue.setText(EMPTY);
    }

    private void updateDecisionControls() {
        if (viewModel == null) {
            return;
        }
        updateReasonValidation();
        boolean selected = viewModel.getSelectedRequest() != null;
        boolean disabled = shuttingDown
                || !viewModel.isBackendReady()
                || !viewModel.isAcceptingDecisions()
                || !selected
                || viewModel.selectedRequestDecidingProperty().get();
        approveButton.setDisable(disabled);
        rejectButton.setDisable(disabled || !isReasonValid());
        rejectionReasonTextArea.setDisable(disabled && !selected);
    }

    private void updateReasonValidation() {
        String text = rejectionReasonTextArea.getText() == null ? "" : rejectionReasonTextArea.getText();
        int length = text.length();
        reasonCountLabel.setText(length + " / " + rejectionReasonMaxLength);
        if (text.isBlank()) {
            validationMessageLabel.setText("Rejection reason is required for manual rejection.");
            return;
        }
        if (length > rejectionReasonMaxLength) {
            validationMessageLabel.setText("Rejection reason is too long.");
            return;
        }
        validationMessageLabel.setText(EMPTY);
    }

    private boolean isReasonValid() {
        String text = rejectionReasonTextArea.getText();
        return text != null && !text.isBlank() && text.trim().length() <= rejectionReasonMaxLength;
    }

    private void showNotification(DecisionNotification notification) {
        Alert.AlertType type = switch (notification.severity()) {
            case INFO -> Alert.AlertType.INFORMATION;
            case WARNING -> Alert.AlertType.WARNING;
            case ERROR -> Alert.AlertType.ERROR;
        };
        Alert alert = new Alert(type);
        alert.setTitle(notification.title());
        alert.setHeaderText(notification.title());
        alert.setContentText(notification.message());
        alert.show();
    }

    private static List<InvoiceItemRow> itemRows(List<InvoiceItem> items) {
        return items.stream()
                .map(item -> new InvoiceItemRow(
                        display(item.getDescription()),
                        item.getQuantity(),
                        item.getUnitPrice(),
                        lineTotal(item)))
                .toList();
    }

    private static BigDecimal lineTotal(InvoiceItem item) {
        BigDecimal quantity = item.getQuantity() == null ? BigDecimal.ZERO : item.getQuantity();
        BigDecimal unitPrice = item.getUnitPrice() == null ? BigDecimal.ZERO : item.getUnitPrice();
        return quantity.multiply(unitPrice);
    }

    private static Invoice invoice(PendingApprovalRequest request) {
        Invoice invoice = request == null ? null : request.getEvent().getInvoice();
        return invoice == null ? new Invoice() : invoice;
    }

    private static Client client(Invoice invoice) {
        Client client = invoice == null ? null : invoice.getClient();
        return client == null ? new Client() : client;
    }

    private static ReadOnlyStringWrapper text(String text) {
        return new ReadOnlyStringWrapper(display(text));
    }

    private static String display(String value) {
        return value == null || value.isBlank() ? MISSING : value;
    }

    private static String formatDate(LocalDate date) {
        return date == null ? MISSING : date.toString();
    }

    private static String enumText(Enum<?> value) {
        return value == null ? MISSING : value.name();
    }

    private static String formatMoney(BigDecimal value) {
        return value == null ? MISSING : MONEY_FORMAT.format(value);
    }

    private static String formatNumber(BigDecimal value) {
        return value == null ? MISSING : NUMBER_FORMAT.format(value);
    }

    private record InvoiceItemRow(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }
}
