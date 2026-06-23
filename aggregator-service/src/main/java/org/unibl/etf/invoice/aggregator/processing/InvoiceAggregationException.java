package org.unibl.etf.invoice.aggregator.processing;

public class InvoiceAggregationException extends Exception {
    public InvoiceAggregationException(String message) {
        super(message);
    }

    public InvoiceAggregationException(String message, Throwable cause) {
        super(message, cause);
    }
}
