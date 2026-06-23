package org.unibl.etf.invoice.approvalclient.ui;

@FunctionalInterface
public interface UiDispatcher {
    void dispatch(Runnable action);
}
