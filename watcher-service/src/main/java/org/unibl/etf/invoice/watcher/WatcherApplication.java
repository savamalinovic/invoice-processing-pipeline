package org.unibl.etf.invoice.watcher;

import java.util.concurrent.CountDownLatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.watcher.config.WatcherConfig;
import org.unibl.etf.invoice.watcher.processing.WatcherService;
import org.unibl.etf.invoice.watcher.tcp.ParserTcpClient;

public final class WatcherApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(WatcherApplication.class);

    private WatcherApplication() {
    }

    public static void main(String[] args) {
        CountDownLatch keepAlive = new CountDownLatch(1);
        WatcherService service = null;

        try {
            WatcherConfig config = new WatcherConfig();
            ParserTcpClient parserClient = new ParserTcpClient(config);
            service = new WatcherService(config, parserClient);
            WatcherService serviceForShutdown = service;

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                serviceForShutdown.close();
                keepAlive.countDown();
            }, "watcher-service-shutdown"));

            service.start();
            keepAlive.await();
        } catch (Exception e) {
            LOGGER.error("Watcher service startup failure", e);
            if (service != null) {
                service.close();
            }
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            System.exit(1);
        }
    }
}
