package org.unibl.etf.invoice.monitor.ui;

@FunctionalInterface
public interface UiDispatcher {
    void dispatch(Runnable action);
}
