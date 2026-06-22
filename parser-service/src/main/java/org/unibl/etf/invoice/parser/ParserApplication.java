package org.unibl.etf.invoice.parser;

import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.parser.config.ParserConfig;
import org.unibl.etf.invoice.parser.messaging.RabbitMqInvoiceEventPublisher;
import org.unibl.etf.invoice.parser.processing.ParserInvoiceProcessor;
import org.unibl.etf.invoice.parser.redis.RedisInvoiceDeduplicationStore;
import org.unibl.etf.invoice.parser.rmi.ValidatorRmiClient;
import org.unibl.etf.invoice.parser.tcp.ParserTcpServer;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParser;

public final class ParserApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(ParserApplication.class);

    private ParserApplication() {
    }

    public static void main(String[] args) {
        CountDownLatch keepAlive = new CountDownLatch(1);
        ParserServiceRuntime runtime = null;

        try {
            ParserConfig config = new ParserConfig();
            LOGGER.info("Parser service startup configuration {}", config);
            LOGGER.info("Parser RabbitMQ publication requires queues bound to exchange={} routingKeys=[{},{}]",
                    RabbitMqTopology.EVENTS_EXCHANGE,
                    RabbitMqTopology.ROUTING_VALIDATED,
                    RabbitMqTopology.ROUTING_REJECTED);

            runtime = createRuntime(config, keepAlive);
            ParserServiceRuntime runtimeForShutdown = runtime;
            Runtime.getRuntime().addShutdownHook(new Thread(runtimeForShutdown::close, "parser-service-shutdown"));
            runtime.start();
            keepAlive.await();
        } catch (Exception e) {
            LOGGER.error("Parser service startup failure", e);
            if (runtime != null) {
                runtime.close();
            }
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            System.exit(1);
        }
    }

    static ParserServiceRuntime createRuntime(ParserConfig config, CountDownLatch keepAlive) {
        InvoiceXmlParser xmlParser = new InvoiceXmlParser();
        RedisInvoiceDeduplicationStore deduplicationStore = new RedisInvoiceDeduplicationStore(config);
        ValidatorRmiClient validatorClient = new ValidatorRmiClient(config);
        InvoiceEventJsonCodec jsonCodec = new InvoiceEventJsonCodec();
        RabbitMqInvoiceEventPublisher publisher = new RabbitMqInvoiceEventPublisher(config, jsonCodec);

        return new ParserServiceRuntime(
                () -> {
                    ParserInvoiceProcessor processor = new ParserInvoiceProcessor(
                            xmlParser,
                            deduplicationStore,
                            validatorClient,
                            publisher);
                    ParserTcpServer tcpServer = new ParserTcpServer(config, processor);
                    return new StartableResource() {
                        @Override
                        public void start() throws Exception {
                            tcpServer.start();
                        }

                        @Override
                        public void close() {
                            tcpServer.close();
                        }
                    };
                },
                new StartableResource() {
                    @Override
                    public void start() throws Exception {
                        publisher.start();
                    }

                    @Override
                    public void close() {
                        publisher.close();
                    }
                },
                deduplicationStore,
                keepAlive);
    }

    interface StartableResource extends AutoCloseable {
        void start() throws Exception;

        @Override
        void close();
    }

    @FunctionalInterface
    interface StartableResourceFactory {
        StartableResource create() throws Exception;
    }

    static final class ParserServiceRuntime implements AutoCloseable {
        private final StartableResourceFactory tcpServerFactory;
        private final StartableResource publisher;
        private final AutoCloseable deduplicationStore;
        private final CountDownLatch keepAlive;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private StartableResource tcpServer;
        private boolean publisherStarted;
        private boolean tcpServerStarted;

        ParserServiceRuntime(
                StartableResourceFactory tcpServerFactory,
                StartableResource publisher,
                AutoCloseable deduplicationStore,
                CountDownLatch keepAlive) {
            this.tcpServerFactory = Objects.requireNonNull(tcpServerFactory, "tcpServerFactory must not be null");
            this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
            this.deduplicationStore = Objects.requireNonNull(deduplicationStore, "deduplicationStore must not be null");
            this.keepAlive = Objects.requireNonNull(keepAlive, "keepAlive must not be null");
        }

        void start() throws Exception {
            try {
                publisher.start();
                publisherStarted = true;
                tcpServer = tcpServerFactory.create();
                tcpServer.start();
                tcpServerStarted = true;
                LOGGER.info("Parser service startup completed");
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
            LOGGER.info("Parser service shutdown beginning");
            if (tcpServer != null) {
                closeResource("parser TCP server", tcpServer);
            }
            if (publisherStarted) {
                closeResource("RabbitMQ publisher", publisher);
            }
            closeResource("Redis deduplication store", deduplicationStore);
            keepAlive.countDown();
            LOGGER.info("Parser service shutdown completed");
        }

        private static void closeResource(String name, AutoCloseable resource) {
            try {
                resource.close();
            } catch (Exception e) {
                LOGGER.warn("Parser service cleanup issue resource={} message={}", name, safeMessage(e.getMessage()));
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
