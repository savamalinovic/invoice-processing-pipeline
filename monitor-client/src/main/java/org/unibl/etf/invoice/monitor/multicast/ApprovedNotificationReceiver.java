package org.unibl.etf.invoice.monitor.multicast;

public interface ApprovedNotificationReceiver extends AutoCloseable {
    void start() throws MonitorReceiverException;

    boolean isRunning();

    @Override
    void close();
}
