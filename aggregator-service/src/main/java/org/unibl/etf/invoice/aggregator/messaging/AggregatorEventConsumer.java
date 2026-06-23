package org.unibl.etf.invoice.aggregator.messaging;

public interface AggregatorEventConsumer extends AutoCloseable {
    void start() throws AggregatorConsumerException;

    @Override
    void close();
}
