package org.unibl.etf.invoice.parser.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.Delivery;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.messaging.json.InvoiceEventJsonCodec;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.parser.config.ParserConfig;

@EnabledIfSystemProperty(named = "rabbitmq.integration.tests", matches = "true")
class RabbitMqInvoiceEventPublisherIntegrationTest {
    private static final long WAIT_SECONDS = 5L;

    @Test
    void publishesPersistentValidatedJsonEventToProductionExchange() throws Exception {
        ParserConfig config = new ParserConfig();
        ConnectionFactory connectionFactory = connectionFactory(config);
        InvoiceEvent event = event(InvoiceStatus.VALIDATED);
        InvoiceEventJsonCodec codec = new InvoiceEventJsonCodec();

        try (Connection connection = connectionFactory.newConnection("parser-service-publisher-test");
                Channel channel = connection.createChannel()) {
            channel.exchangeDeclare(
                    RabbitMqTopology.EVENTS_EXCHANGE,
                    RabbitMqTopology.EVENTS_EXCHANGE_TYPE,
                    true,
                    false,
                    false,
                    null);
            String queueName = channel.queueDeclare("", false, true, true, null).getQueue();
            channel.queueBind(queueName, RabbitMqTopology.EVENTS_EXCHANGE, RabbitMqTopology.ROUTING_VALIDATED);
            BlockingQueue<Delivery> deliveries = new ArrayBlockingQueue<>(1);
            String consumerTag = channel.basicConsume(queueName, true, (tag, delivery) -> deliveries.offer(delivery), tag -> {
            });

            RabbitMqInvoiceEventPublisher publisher = new RabbitMqInvoiceEventPublisher(config);
            try {
                publisher.start();
                publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event);

                Delivery delivery = deliveries.poll(WAIT_SECONDS, TimeUnit.SECONDS);
                assertNotNull(delivery);
                assertEquals(RabbitMqTopology.ROUTING_VALIDATED, delivery.getEnvelope().getRoutingKey());
                assertEquals(2, delivery.getProperties().getDeliveryMode());
                assertEquals("application/json", delivery.getProperties().getContentType());
                assertEquals("UTF-8", delivery.getProperties().getContentEncoding());
                assertEquals(event.getMessageId(), delivery.getProperties().getMessageId());
                assertEquals(RabbitMqTopology.ROUTING_VALIDATED, delivery.getProperties().getType());
                assertEquals(event, codec.deserialize(delivery.getBody()));
            } finally {
                publisher.close();
                channel.basicCancel(consumerTag);
            }
        }
    }

    @Test
    void mandatoryPublishToUnboundTemporaryExchangeFails() throws Exception {
        ParserConfig config = new ParserConfig();
        ConnectionFactory connectionFactory = connectionFactory(config);
        String temporaryExchange = "invoices.events.test." + UUID.randomUUID();
        RabbitMqInvoiceEventPublisher publisher = new RabbitMqInvoiceEventPublisher(config, temporaryExchange);

        try {
            publisher.start();
            assertThrows(InvoicePublishingException.class,
                    () -> publisher.publish(RabbitMqTopology.ROUTING_VALIDATED, event(InvoiceStatus.VALIDATED)));
        } finally {
            publisher.close();
            deleteTemporaryExchange(connectionFactory, temporaryExchange);
        }
    }

    private static ConnectionFactory connectionFactory(ParserConfig config) {
        ConnectionFactory connectionFactory = new ConnectionFactory();
        connectionFactory.setHost(config.getRabbitMqHost());
        connectionFactory.setPort(config.getRabbitMqPort());
        connectionFactory.setVirtualHost(config.getRabbitMqVirtualHost());
        connectionFactory.setUsername(config.getRabbitMqUsername());
        config.getRabbitMqPassword().ifPresent(connectionFactory::setPassword);
        connectionFactory.setConnectionTimeout(config.getRabbitMqConnectionTimeoutMs());
        connectionFactory.setRequestedHeartbeat(config.getRabbitMqRequestedHeartbeatSeconds());
        connectionFactory.setAutomaticRecoveryEnabled(true);
        connectionFactory.setTopologyRecoveryEnabled(true);
        return connectionFactory;
    }

    private static void deleteTemporaryExchange(ConnectionFactory connectionFactory, String exchange) throws Exception {
        try (Connection connection = connectionFactory.newConnection("parser-service-publisher-test-cleanup");
                Channel channel = connection.createChannel()) {
            channel.exchangeDelete(exchange);
        }
    }

    private static InvoiceEvent event(InvoiceStatus status) {
        return new InvoiceEvent(
                "message-" + UUID.randomUUID(),
                "2026-06-22T12:15:30Z",
                status,
                invoice(),
                List.of(),
                null,
                0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-" + UUID.randomUUID(),
                new Client("RabbitMQ Client", "1234567890123", "rabbitmq@example.com"),
                LocalDate.of(2026, 6, 22),
                "BAM",
                List.of(new InvoiceItem("Message publication", BigDecimal.ONE, new BigDecimal("10.00"))),
                new BigDecimal("10.00"),
                RateSource.CACHE);
    }
}
