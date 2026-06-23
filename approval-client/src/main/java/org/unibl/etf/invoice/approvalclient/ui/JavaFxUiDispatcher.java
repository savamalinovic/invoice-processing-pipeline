package org.unibl.etf.invoice.approvalclient.ui;

import java.util.Objects;

import javafx.application.Platform;

public final class JavaFxUiDispatcher implements UiDispatcher {
    @Override
    public void dispatch(Runnable action) {
        Objects.requireNonNull(action, "action must not be null");
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }
}
