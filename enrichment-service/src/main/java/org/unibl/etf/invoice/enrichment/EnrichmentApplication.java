package org.unibl.etf.invoice.enrichment;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;
import org.unibl.etf.invoice.enrichment.messaging.RabbitMqEnrichmentEventPublisher;
import org.unibl.etf.invoice.enrichment.messaging.RabbitMqRetryReadyInvoiceConsumer;
import org.unibl.etf.invoice.enrichment.messaging.RabbitMqValidatedInvoiceConsumer;
import org.unibl.etf.invoice.enrichment.processing.EnrichmentEventFactory;
import org.unibl.etf.invoice.enrichment.processing.EnrichmentInvoiceEventHandler;
import org.unibl.etf.invoice.enrichment.processing.InvoiceAmountCalculator;
import org.unibl.etf.invoice.enrichment.rate.CachedExchangeRateProvider;
import org.unibl.etf.invoice.enrichment.rate.OpenExchangeRateApiClient;
import org.unibl.etf.invoice.enrichment.rate.RedisExchangeRateCache;

public final class EnrichmentApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(EnrichmentApplication.class);

    private EnrichmentApplication() {
    }

    public static void main(String[] args) {
        CountDownLatch keepAlive = new CountDownLatch(1);
        EnrichmentServiceRuntime runtime = null;

        try {
            EnrichmentConfig config = new EnrichmentConfig();
            LOGGER.info("Enrichment service startup configuration {}", config);
            LOGGER.info("Enrichment RabbitMQ publication requires downstream queues bound for routingKeys=[{},{}]",
                    RabbitMqTopology.ROUTING_ENRICHED,
                    RabbitMqTopology.ROUTING_FAILED);

            runtime = createRuntime(config, keepAlive);
            EnrichmentServiceRuntime runtimeForShutdown = runtime;
            Runtime.getRuntime().addShutdownHook(
                    new Thread(runtimeForShutdown::close, "enrichment-service-shutdown"));
            runtime.start();
            keepAlive.await();
        } catch (Exception e) {
            LOGGER.error("Enrichment service startup failure", e);
            if (runtime != null) {
                runtime.close();
            }
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            System.exit(1);
        }
    }

    static EnrichmentServiceRuntime createRuntime(EnrichmentConfig config, CountDownLatch keepAlive) {
        InvoiceEventJsonCodec jsonCodec = new InvoiceEventJsonCodec();
        RedisExchangeRateCache rateCache = new RedisExchangeRateCache(config);
        OpenExchangeRateApiClient apiClient = new OpenExchangeRateApiClient(config);
        CachedExchangeRateProvider rateProvider = new CachedExchangeRateProvider(rateCache, apiClient, Clock.systemUTC());
        InvoiceAmountCalculator amountCalculator = new InvoiceAmountCalculator();
        EnrichmentEventFactory eventFactory = new EnrichmentEventFactory();
        RabbitMqEnrichmentEventPublisher publisher = new RabbitMqEnrichmentEventPublisher(config, jsonCodec);

        return new EnrichmentServiceRuntime(
                resource(publisher::start, publisher),
                new LazyConsumerResources(
                        config,
                        jsonCodec,
                        rateProvider,
                        amountCalculator,
                        eventFactory,
                        publisher),
                noOpResource(),
                rateCache,
                keepAlive);
    }

    private static final class LazyConsumerResources implements StartableResource {
        private final EnrichmentConfig config;
        private final InvoiceEventJsonCodec jsonCodec;
        private final CachedExchangeRateProvider rateProvider;
        private final InvoiceAmountCalculator amountCalculator;
        private final EnrichmentEventFactory eventFactory;
        private final RabbitMqEnrichmentEventPublisher publisher;

        private RabbitMqValidatedInvoiceConsumer validatedConsumer;
        private RabbitMqRetryReadyInvoiceConsumer retryReadyConsumer;
        private boolean validatedConsumerStarted;
        private boolean retryReadyConsumerStarted;

        private LazyConsumerResources(
                EnrichmentConfig config,
                InvoiceEventJsonCodec jsonCodec,
                CachedExchangeRateProvider rateProvider,
                InvoiceAmountCalculator amountCalculator,
                EnrichmentEventFactory eventFactory,
                RabbitMqEnrichmentEventPublisher publisher) {
            this.config = config;
            this.jsonCodec = jsonCodec;
            this.rateProvider = rateProvider;
            this.amountCalculator = amountCalculator;
            this.eventFactory = eventFactory;
            this.publisher = publisher;
        }

        @Override
        public void start() throws Exception {
            EnrichmentInvoiceEventHandler handler = new EnrichmentInvoiceEventHandler(
                    rateProvider,
                    amountCalculator,
                    eventFactory,
                    publisher,
                    config.getEnrichmentMaxRetryCount(),
                    config.getEnrichmentTotalBamScale());
            validatedConsumer = new RabbitMqValidatedInvoiceConsumer(config, handler, jsonCodec);
            retryReadyConsumer = new RabbitMqRetryReadyInvoiceConsumer(config, handler, jsonCodec);
            validatedConsumer.start();
            validatedConsumerStarted = true;
            retryReadyConsumer.start();
            retryReadyConsumerStarted = true;
        }

        @Override
        public void close() {
            if (retryReadyConsumerStarted) {
                retryReadyConsumer.close();
            }
            if (validatedConsumerStarted) {
                validatedConsumer.close();
            }
        }
    }

    private static StartableResource noOpResource() {
        return new StartableResource() {
            @Override
            public void start() {
            }

            @Override
            public void close() {
            }
        };
    }

    interface StartableResource extends AutoCloseable {
        void start() throws Exception;

        @Override
        void close();
    }

    @FunctionalInterface
    interface StartAction {
        void start() throws Exception;
    }

    private static StartableResource resource(StartAction startAction, AutoCloseable closeAction) {
        return new StartableResource() {
            @Override
            public void start() throws Exception {
                startAction.start();
            }

            @Override
            public void close() {
                try {
                    closeAction.close();
                } catch (Exception e) {
                    throw new IllegalStateException("Resource close failed", e);
                }
            }
        };
    }

    static final class EnrichmentServiceRuntime implements AutoCloseable {
        private final StartableResource publisher;
        private final StartableResource validatedConsumer;
        private final StartableResource retryReadyConsumer;
        private final AutoCloseable rateCache;
        private final CountDownLatch keepAlive;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private boolean publisherStarted;
        private boolean validatedConsumerStarted;
        private boolean retryReadyConsumerStarted;

        EnrichmentServiceRuntime(
                StartableResource publisher,
                StartableResource validatedConsumer,
                StartableResource retryReadyConsumer,
                AutoCloseable rateCache,
                CountDownLatch keepAlive) {
            this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
            this.validatedConsumer = Objects.requireNonNull(validatedConsumer, "validatedConsumer must not be null");
            this.retryReadyConsumer = Objects.requireNonNull(retryReadyConsumer,
                    "retryReadyConsumer must not be null");
            this.rateCache = Objects.requireNonNull(rateCache, "rateCache must not be null");
            this.keepAlive = Objects.requireNonNull(keepAlive, "keepAlive must not be null");
        }

        void start() throws Exception {
            try {
                publisher.start();
                publisherStarted = true;
                validatedConsumer.start();
                validatedConsumerStarted = true;
                retryReadyConsumer.start();
                retryReadyConsumerStarted = true;
                LOGGER.info("Enrichment service startup completed");
            } catch (Exception e) {
                if (publisherStarted && !validatedConsumerStarted) {
                    closeResource("RabbitMQ validated consumer", validatedConsumer);
                }
                close();
                throw e;
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }

            LOGGER.info("Enrichment service shutdown beginning");
            if (retryReadyConsumerStarted) {
                closeResource("RabbitMQ retry-ready consumer", retryReadyConsumer);
            }
            if (validatedConsumerStarted) {
                closeResource("RabbitMQ validated consumer", validatedConsumer);
            }
            if (publisherStarted) {
                closeResource("RabbitMQ publisher", publisher);
            }
            closeResource("Redis rate cache", rateCache);
            keepAlive.countDown();
            LOGGER.info("Enrichment service shutdown completed");
        }

        private static void closeResource(String name, AutoCloseable resource) {
            try {
                resource.close();
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                LOGGER.error("Enrichment service shutdown cleanup failure resource={} message={}",
                        name,
                        safeMessage(e.getMessage()),
                        e);
            }
        }

        private static String safeMessage(String message) {
            if (message == null) {
                return "<none>";
            }
            return message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        }
    }
}
