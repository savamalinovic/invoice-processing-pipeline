package org.unibl.etf.invoice.watcher;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WatcherApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(WatcherApplication.class);

    private WatcherApplication() {
    }

    public static void main(String[] args) {
        LOGGER.info("Watcher service skeleton started.");
    }
}
