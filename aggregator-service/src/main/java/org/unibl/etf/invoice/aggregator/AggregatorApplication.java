package org.unibl.etf.invoice.aggregator;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.aggregator.config.AggregatorConfig;
import org.unibl.etf.invoice.aggregator.messaging.AggregatorRoutingPolicy;
import org.unibl.etf.invoice.aggregator.messaging.RabbitMqAggregatorEventConsumer;
import org.unibl.etf.invoice.aggregator.processing.InvoiceEventReducer;
import org.unibl.etf.invoice.aggregator.processing.RepositoryAggregatorEventProcessor;
import org.unibl.etf.invoice.aggregator.repository.AggregatedInvoiceRepository;
import org.unibl.etf.invoice.aggregator.repository.RedisAggregatedInvoiceRepository;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;

public final class AggregatorApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(AggregatorApplication.class);

    private AggregatorApplication() {
    }

    public static void main(String[] args) {
        int status = run(new CountDownLatch(1));
        if (status != 0) {
            System.exit(status);
        }
    }

    static int run(CountDownLatch keepAlive) {
        AggregatorServiceRuntime runtime = null;
        try {
            AggregatorConfig config = new AggregatorConfig();
            LOGGER.info(
                    "Aggregator service startup configuration redisHost={} redisPort={} redisDatabase={} rabbitMqHost={} rabbitMqPort={} rabbitMqVirtualHost={} prefetch={} consumerCount={}",
                    config.getRedisHost(),
                    config.getRedisPort(),
                    config.getRedisDatabase(),
                    config.getRabbitMqHost(),
                    config.getRabbitMqPort(),
                    config.getRabbitMqVirtualHost(),
                    config.getRabbitMqConsumerPrefetch(),
                    config.getRabbitMqConsumerCount());
            LOGGER.info("Aggregator RabbitMQ durable lifecycle sink queue={} exchange={} retryReadySupported=false",
                    RabbitMqTopology.QUEUE_AGGREGATOR_EVENTS,
                    RabbitMqTopology.EVENTS_EXCHANGE);

            runtime = createRuntime(config, keepAlive);
            AggregatorServiceRuntime runtimeForShutdown = runtime;
            Runtime.getRuntime().addShutdownHook(new Thread(
                    runtimeForShutdown::close,
                    "aggregator-service-shutdown"));
            runtime.start();
            keepAlive.await();
            return 0;
        } catch (Exception e) {
            LOGGER.error("Aggregator service startup failure", e);
            if (runtime != null) {
                runtime.close();
            }
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return 1;
        }
    }

    static AggregatorServiceRuntime createRuntime(AggregatorConfig config, CountDownLatch keepAlive) {
        AggregatedInvoiceRecordJsonCodec recordJsonCodec = new AggregatedInvoiceRecordJsonCodec();
        InvoiceEventReducer reducer = new InvoiceEventReducer(Clock.systemUTC());
        AggregatedInvoiceRepository repository = new RedisAggregatedInvoiceRepository(config, recordJsonCodec, reducer);
        RepositoryAggregatorEventProcessor processor = new RepositoryAggregatorEventProcessor(repository);
        InvoiceEventJsonCodec eventJsonCodec = new InvoiceEventJsonCodec();
        AggregatorRoutingPolicy routingPolicy = new AggregatorRoutingPolicy();
        RabbitMqAggregatorEventConsumer consumer = new RabbitMqAggregatorEventConsumer(
                config,
                eventJsonCodec,
                routingPolicy,
                processor);
        return new AggregatorServiceRuntime(consumer, repository, keepAlive);
    }

    static final class AggregatorServiceRuntime implements AutoCloseable {
        private final RabbitMqAggregatorEventConsumer consumer;
        private final AggregatedInvoiceRepository repository;
        private final CountDownLatch keepAlive;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private boolean consumerStarted;

        AggregatorServiceRuntime(
                RabbitMqAggregatorEventConsumer consumer,
                AggregatedInvoiceRepository repository,
                CountDownLatch keepAlive) {
            this.consumer = Objects.requireNonNull(consumer, "consumer must not be null");
            this.repository = Objects.requireNonNull(repository, "repository must not be null");
            this.keepAlive = Objects.requireNonNull(keepAlive, "keepAlive must not be null");
        }

        void start() throws Exception {
            try {
                consumer.start();
                consumerStarted = true;
                LOGGER.info("Aggregator service startup completed");
            } catch (Exception e) {
                close();
                throw e;
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }

            LOGGER.info("Aggregator service shutdown beginning");
            if (consumerStarted) {
                closeResource("RabbitMQ aggregator consumer", consumer);
            }
            closeResource("Redis aggregation repository", repository);
            keepAlive.countDown();
            LOGGER.info("Aggregator service shutdown completed");
        }

        private static void closeResource(String name, AutoCloseable resource) {
            try {
                resource.close();
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                LOGGER.error("Aggregator service shutdown cleanup failure resource={} message={}",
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
