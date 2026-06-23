package org.unibl.etf.invoice.approvalclient;

import java.io.IOException;
import java.net.URL;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approvalclient.ui.ApprovalClientController;
import org.unibl.etf.invoice.approvalclient.ui.ApprovalClientRuntime;
import org.unibl.etf.invoice.approvalclient.ui.ApprovalClientViewModel;
import org.unibl.etf.invoice.approvalclient.ui.JavaFxPendingApprovalListener;
import org.unibl.etf.invoice.approvalclient.ui.JavaFxUiDispatcher;
import org.unibl.etf.invoice.approvalclient.ui.UiDispatcher;

public class ApprovalClientApplication extends Application {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalClientApplication.class);
    private static final String VIEW_RESOURCE =
            "/org/unibl/etf/invoice/approvalclient/ui/approval-client-view.fxml";
    private static final String STYLESHEET_RESOURCE =
            "/org/unibl/etf/invoice/approvalclient/ui/approval-client.css";

    private ApprovalClientRuntime runtime;
    private ApprovalClientController controller;

    public static void main(String[] args) {
        Application.launch(args);
    }

    @Override
    public void start(Stage primaryStage) throws IOException {
        LOGGER.info("JavaFX approval client application starting");
        UiDispatcher dispatcher = new JavaFxUiDispatcher();
        ApprovalClientViewModel viewModel = new ApprovalClientViewModel(dispatcher);
        JavaFxPendingApprovalListener listenerBridge = new JavaFxPendingApprovalListener(dispatcher);
        runtime = new ApprovalClientRuntime(listenerBridge, dispatcher);

        FXMLLoader loader = new FXMLLoader(resource(VIEW_RESOURCE));
        Parent root = loader.load();
        controller = loader.getController();
        controller.setViewModel(viewModel);
        listenerBridge.attach(controller.listenerSink());

        Scene scene = new Scene(root, 1200, 750);
        scene.getStylesheets().add(resource(STYLESHEET_RESOURCE).toExternalForm());
        primaryStage.setTitle("Invoice Approval Client");
        primaryStage.setMinWidth(980);
        primaryStage.setMinHeight(620);
        primaryStage.setScene(scene);
        primaryStage.setOnCloseRequest(event -> beginShutdown());
        primaryStage.show();

        viewModel.markConnecting();
        runtime.start(new ApprovalClientRuntime.StartupCallbacks() {
            @Override
            public void onStartupSucceeded(ApprovalClientRuntime.StartupResult result) {
                controller.onBackendReady(result.backend(), result.config(), result.initialSnapshot());
            }

            @Override
            public void onStartupFailed(String safeMessage) {
                controller.onBackendStartupFailed(safeMessage);
            }
        });
    }

    @Override
    public void stop() {
        beginShutdown();
    }

    private void beginShutdown() {
        if (controller != null) {
            controller.beginShutdown();
        }
        if (runtime != null) {
            runtime.closeAsync();
        }
    }

    private static URL resource(String name) {
        URL resource = ApprovalClientApplication.class.getResource(name);
        if (resource == null) {
            LOGGER.error("Required JavaFX resource is missing resource={}", name);
            throw new IllegalStateException("Missing resource " + name);
        }
        return resource;
    }
}
