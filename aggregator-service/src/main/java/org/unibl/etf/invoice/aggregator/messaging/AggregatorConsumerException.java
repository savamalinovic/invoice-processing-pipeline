package org.unibl.etf.invoice.aggregator.messaging;

public class AggregatorConsumerException extends Exception {
    public AggregatorConsumerException(String message) {
        super(message);
    }

    public AggregatorConsumerException(String message, Throwable cause) {
        super(message, cause);
    }
}
