package org.unibl.etf.invoice.aggregator.repository;

public class AggregatedInvoiceRepositoryException extends Exception {
    private final boolean retryable;

    public AggregatedInvoiceRepositoryException(String message) {
        this(message, true);
    }

    public AggregatedInvoiceRepositoryException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public AggregatedInvoiceRepositoryException(String message, Throwable cause) {
        this(message, cause, true);
    }

    public AggregatedInvoiceRepositoryException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
