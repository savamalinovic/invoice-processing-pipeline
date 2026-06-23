package org.unibl.etf.invoice.approvalclient.messaging;

public class ManualDecisionPublishingException extends Exception {
    public ManualDecisionPublishingException(String message) {
        super(message);
    }

    public ManualDecisionPublishingException(String message, Throwable cause) {
        super(message, cause);
    }
}
