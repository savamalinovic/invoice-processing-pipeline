package org.unibl.etf.invoice.enrichment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class EnrichmentApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(EnrichmentApplication.class);

    private EnrichmentApplication() {
    }

    public static void main(String[] args) {
        LOGGER.info("Enrichment service skeleton started");
    }
}
