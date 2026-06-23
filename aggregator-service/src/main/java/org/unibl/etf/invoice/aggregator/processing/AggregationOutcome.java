package org.unibl.etf.invoice.aggregator.processing;

public enum AggregationOutcome {
    CREATED,
    UPDATED,
    DUPLICATE,
    STALE,
    NO_CHANGE
}
