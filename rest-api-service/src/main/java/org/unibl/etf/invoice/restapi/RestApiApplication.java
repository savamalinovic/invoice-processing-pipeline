package org.unibl.etf.invoice.restapi;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.restapi.config.RestApiConfig;
import org.unibl.etf.invoice.restapi.repository.RedisInvoiceQueryRepository;
import org.unibl.etf.invoice.restapi.server.RestApiServer;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

public final class RestApiApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(RestApiApplication.class);

    private RestApiApplication() {
    }

    public static void main(String[] args) throws InterruptedException {
        CountDownLatch shutdownLatch = new CountDownLatch(1);
        List<AutoCloseable> closeables = new ArrayList<>();
        try {
            RestApiConfig config = new RestApiConfig();
            AggregatedInvoiceRecordJsonCodec recordJsonCodec = new AggregatedInvoiceRecordJsonCodec();
            RedisInvoiceQueryRepository repository = new RedisInvoiceQueryRepository(config, recordJsonCodec);
            closeables.add(repository);
            InvoiceQueryService queryService = new InvoiceQueryService(repository, config.getStatsAverageScale());
            RestApiServer server = new RestApiServer(config, queryService, Clock.systemUTC());
            closeables.add(0, server);
            server.start();

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                closeAll(closeables);
                shutdownLatch.countDown();
            }, "rest-api-shutdown"));

            LOGGER.info("REST API service started endpoint={}", config.httpBaseUri());
            shutdownLatch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            closeAll(closeables);
            throw e;
        } catch (Exception e) {
            LOGGER.error("REST API service startup failed", e);
            closeAll(closeables);
        }
    }

    private static void closeAll(List<AutoCloseable> closeables) {
        for (AutoCloseable closeable : closeables) {
            try {
                closeable.close();
            } catch (Exception e) {
                LOGGER.error("REST API shutdown failure", e);
            }
        }
    }
}
