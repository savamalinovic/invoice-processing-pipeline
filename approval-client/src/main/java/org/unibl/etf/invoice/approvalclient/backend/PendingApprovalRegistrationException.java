package org.unibl.etf.invoice.approvalclient.backend;

public class PendingApprovalRegistrationException extends Exception {
    public PendingApprovalRegistrationException(String message) {
        super(message);
    }

    public PendingApprovalRegistrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
