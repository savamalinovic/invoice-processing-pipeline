package org.unibl.etf.invoice.aggregator.processing;

public class AggregatorEventProcessingException extends Exception {
    private final boolean requeue;

    public AggregatorEventProcessingException(String message, boolean requeue) {
        super(message);
        this.requeue = requeue;
    }

    public AggregatorEventProcessingException(String message, Throwable cause, boolean requeue) {
        super(message, cause);
        this.requeue = requeue;
    }

    public boolean shouldRequeue() {
        return requeue;
    }
}
