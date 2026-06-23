package org.unibl.etf.invoice.approvalclient.backend;

public class ApprovalClientBackendException extends Exception {
    public ApprovalClientBackendException(String message) {
        super(message);
    }

    public ApprovalClientBackendException(String message, Throwable cause) {
        super(message, cause);
    }
}
