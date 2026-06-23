package org.unibl.etf.invoice.common.aggregation.json;

public class AggregatedInvoiceRecordJsonException extends Exception {
    public AggregatedInvoiceRecordJsonException(String message) {
        super(message);
    }

    public AggregatedInvoiceRecordJsonException(String message, Throwable cause) {
        super(message, cause);
    }
}
