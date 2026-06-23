package org.unibl.etf.invoice.aggregator.processing;

public class InvoiceAggregationException extends Exception {
    private final boolean invalidIncomingEvent;

    public InvoiceAggregationException(String message) {
        this(message, true);
    }

    public InvoiceAggregationException(String message, boolean invalidIncomingEvent) {
        super(message);
        this.invalidIncomingEvent = invalidIncomingEvent;
    }

    public InvoiceAggregationException(String message, Throwable cause) {
        this(message, cause, true);
    }

    public InvoiceAggregationException(String message, Throwable cause, boolean invalidIncomingEvent) {
        super(message, cause);
        this.invalidIncomingEvent = invalidIncomingEvent;
    }

    public boolean isInvalidIncomingEvent() {
        return invalidIncomingEvent;
    }
}
