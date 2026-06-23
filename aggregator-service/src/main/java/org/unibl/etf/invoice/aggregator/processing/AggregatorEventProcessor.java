package org.unibl.etf.invoice.aggregator.processing;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

@FunctionalInterface
public interface AggregatorEventProcessor {
    AggregationResult process(InvoiceEvent event) throws AggregatorEventProcessingException;
}
