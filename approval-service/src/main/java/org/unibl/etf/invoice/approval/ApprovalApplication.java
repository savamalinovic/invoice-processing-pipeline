package org.unibl.etf.invoice.approval;

import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.approval.config.ApprovalConfig;
import org.unibl.etf.invoice.approval.messaging.RabbitMqApprovalEventPublisher;
import org.unibl.etf.invoice.approval.messaging.RabbitMqEnrichedInvoiceConsumer;
import org.unibl.etf.invoice.approval.processing.ApprovalDecisionHandler;
import org.unibl.etf.invoice.approval.processing.ApprovalEventFactory;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;

public final class ApprovalApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalApplication.class);

    private ApprovalApplication() {
    }

    public static void main(String[] args) {
        CountDownLatch keepAlive = new CountDownLatch(1);
        ApprovalServiceRuntime runtime = null;

        try {
            ApprovalConfig config = new ApprovalConfig();
            LOGGER.info("Approval service startup configuration {}", config);
            LOGGER.info("Approval RabbitMQ mandatory publication requires downstream queues bound for routingKeys=[{},{}]",
                    RabbitMqTopology.ROUTING_APPROVED,
                    RabbitMqTopology.ROUTING_PENDING_APPROVAL);

            runtime = createRuntime(config, keepAlive);
            ApprovalServiceRuntime runtimeForShutdown = runtime;
            Runtime.getRuntime().addShutdownHook(new Thread(runtimeForShutdown::close, "approval-service-shutdown"));
            runtime.start();
            keepAlive.await();
        } catch (Exception e) {
            LOGGER.error("Approval service startup failure", e);
            if (runtime != null) {
                runtime.close();
            }
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            System.exit(1);
        }
    }

    static ApprovalServiceRuntime createRuntime(ApprovalConfig config, CountDownLatch keepAlive) {
        InvoiceEventJsonCodec jsonCodec = new InvoiceEventJsonCodec();
        ApprovalEventFactory eventFactory = new ApprovalEventFactory();
        RabbitMqApprovalEventPublisher publisher = new RabbitMqApprovalEventPublisher(config, jsonCodec);
        StartableResource publisherResource = resource(publisher::start, publisher);
        StartableResource consumerResource = new LazyConsumerResource(config, jsonCodec, eventFactory, publisher);
        return new ApprovalServiceRuntime(publisherResource, consumerResource, keepAlive);
    }

    private static final class LazyConsumerResource implements StartableResource {
        private final ApprovalConfig config;
        private final InvoiceEventJsonCodec jsonCodec;
        private final ApprovalEventFactory eventFactory;
        private final RabbitMqApprovalEventPublisher publisher;

        private RabbitMqEnrichedInvoiceConsumer consumer;
        private boolean consumerStarted;

        private LazyConsumerResource(
                ApprovalConfig config,
                InvoiceEventJsonCodec jsonCodec,
                ApprovalEventFactory eventFactory,
                RabbitMqApprovalEventPublisher publisher) {
            this.config = config;
            this.jsonCodec = jsonCodec;
            this.eventFactory = eventFactory;
            this.publisher = publisher;
        }

        @Override
        public void start() throws Exception {
            ApprovalDecisionHandler handler = new ApprovalDecisionHandler(
                    eventFactory,
                    publisher,
                    config.getApprovalAutoThresholdBam());
            consumer = new RabbitMqEnrichedInvoiceConsumer(config, handler, jsonCodec);
            consumer.start();
            consumerStarted = true;
        }

        @Override
        public void close() {
            if (consumerStarted) {
                consumer.close();
            }
        }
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

    static final class ApprovalServiceRuntime implements AutoCloseable {
        private final StartableResource publisher;
        private final StartableResource consumer;
        private final CountDownLatch keepAlive;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private boolean publisherStarted;
        private boolean consumerStarted;

        ApprovalServiceRuntime(StartableResource publisher, StartableResource consumer, CountDownLatch keepAlive) {
            this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
            this.consumer = Objects.requireNonNull(consumer, "consumer must not be null");
            this.keepAlive = Objects.requireNonNull(keepAlive, "keepAlive must not be null");
        }

        void start() throws Exception {
            try {
                publisher.start();
                publisherStarted = true;
                consumer.start();
                consumerStarted = true;
                LOGGER.info("Approval service startup completed");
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

            LOGGER.info("Approval service shutdown beginning");
            if (consumerStarted) {
                closeResource("RabbitMQ enriched consumer", consumer);
            }
            if (publisherStarted) {
                closeResource("RabbitMQ publisher", publisher);
            }
            keepAlive.countDown();
            LOGGER.info("Approval service shutdown completed");
        }

        private static void closeResource(String name, AutoCloseable resource) {
            try {
                resource.close();
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                LOGGER.error("Approval service shutdown cleanup failure resource={} message={}",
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
