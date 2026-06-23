package org.unibl.etf.invoice.monitor.multicast;

public class MonitorReceiverException extends Exception {
    private static final long serialVersionUID = 1L;

    public MonitorReceiverException(String message) {
        super(message);
    }

    public MonitorReceiverException(String message, Throwable cause) {
        super(message, cause);
    }
}
