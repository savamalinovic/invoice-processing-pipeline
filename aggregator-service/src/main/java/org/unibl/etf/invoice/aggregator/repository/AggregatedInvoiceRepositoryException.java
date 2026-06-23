package org.unibl.etf.invoice.aggregator.repository;

public class AggregatedInvoiceRepositoryException extends Exception {
    public AggregatedInvoiceRepositoryException(String message) {
        super(message);
    }

    public AggregatedInvoiceRepositoryException(String message, Throwable cause) {
        super(message, cause);
    }
}
