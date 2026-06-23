package org.unibl.etf.invoice.monitor;

import java.io.IOException;
import java.net.URL;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.monitor.config.MonitorConfig;
import org.unibl.etf.invoice.monitor.ui.JavaFxApprovedNotificationListener;
import org.unibl.etf.invoice.monitor.ui.JavaFxUiDispatcher;
import org.unibl.etf.invoice.monitor.ui.MonitorController;
import org.unibl.etf.invoice.monitor.ui.MonitorRuntime;
import org.unibl.etf.invoice.monitor.ui.MonitorViewModel;
import org.unibl.etf.invoice.monitor.ui.UiDispatcher;

public class MonitorClientApplication extends Application {
    private static final Logger LOGGER = LoggerFactory.getLogger(MonitorClientApplication.class);
    private static final String VIEW_RESOURCE = "/org/unibl/etf/invoice/monitor/ui/monitor-view.fxml";
    private static final String STYLESHEET_RESOURCE = "/org/unibl/etf/invoice/monitor/ui/monitor.css";
    private static final int DEFAULT_MAX_ROWS = 1000;
    private static final int DEFAULT_DUPLICATE_CACHE_CAPACITY = 5000;
    private static final String DEFAULT_ENDPOINT = "239.0.0.1:4446";

    private MonitorRuntime runtime;
    private MonitorController controller;
    private MonitorViewModel viewModel;

    public static void main(String[] args) {
        Application.launch(args);
    }

    @Override
    public void start(Stage primaryStage) throws IOException {
        LOGGER.info("JavaFX monitor client GUI started");
        UiDispatcher dispatcher = new JavaFxUiDispatcher();
        MonitorConfig displayConfig = null;
        String startupError = null;
        try {
            displayConfig = new MonitorConfig();
        } catch (RuntimeException e) {
            LOGGER.error("Monitor configuration load failure", e);
            startupError = safeStartupMessage(e);
        }
        viewModel = new MonitorViewModel(
                dispatcher,
                displayConfig == null ? DEFAULT_MAX_ROWS : displayConfig.getMaxRows(),
                displayConfig == null ? DEFAULT_DUPLICATE_CACHE_CAPACITY : displayConfig.getDuplicateCacheCapacity());
        JavaFxApprovedNotificationListener listenerBridge = new JavaFxApprovedNotificationListener(dispatcher);
        runtime = new MonitorRuntime(listenerBridge, dispatcher);

        FXMLLoader loader = new FXMLLoader(resource(VIEW_RESOURCE));
        Parent root = loader.load();
        controller = loader.getController();
        controller.setViewModel(viewModel);
        listenerBridge.attach(controller.listenerSink());

        Scene scene = new Scene(root, 1100, 650);
        scene.getStylesheets().add(resource(STYLESHEET_RESOURCE).toExternalForm());
        primaryStage.setTitle("Invoice Processing Monitor");
        primaryStage.setMinWidth(900);
        primaryStage.setMinHeight(560);
        primaryStage.setScene(scene);
        primaryStage.setOnCloseRequest(event -> beginShutdown());
        primaryStage.show();

        String endpoint = displayConfig == null ? DEFAULT_ENDPOINT : displayConfig.endpointDescription();
        viewModel.markStarting(endpoint);
        if (startupError != null) {
            controller.onStartupFailed(startupError);
            return;
        }
        runtime.start(new MonitorRuntime.StartupCallbacks() {
            @Override
            public void onStartupSucceeded(MonitorRuntime.StartupResult result) {
                viewModel.markListening(result.config().endpointDescription());
            }

            @Override
            public void onStartupFailed(String safeMessage) {
                controller.onStartupFailed(safeMessage);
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
        URL resource = MonitorClientApplication.class.getResource(name);
        if (resource == null) {
            LOGGER.error("Required JavaFX monitor resource is missing resource={}", name);
            throw new IllegalStateException("Missing resource " + name);
        }
        return resource;
    }

    private static String safeStartupMessage(Throwable throwable) {
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) {
            message = throwable.getClass().getSimpleName();
        }
        return "Could not load monitor configuration: "
                + message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }
}
