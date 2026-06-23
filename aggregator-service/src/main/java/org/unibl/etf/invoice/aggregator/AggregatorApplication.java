package org.unibl.etf.invoice.aggregator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AggregatorApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(AggregatorApplication.class);

    private AggregatorApplication() {
    }

    public static void main(String[] args) {
        LOGGER.info("Aggregator service skeleton started");
    }
}
