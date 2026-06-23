package org.unibl.etf.invoice.approvalclient.ui;

public record DecisionNotification(Severity severity, String title, String message) {
    public enum Severity {
        INFO,
        WARNING,
        ERROR
    }
}
