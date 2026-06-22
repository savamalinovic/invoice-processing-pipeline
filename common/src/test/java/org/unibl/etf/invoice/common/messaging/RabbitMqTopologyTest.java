package org.unibl.etf.invoice.common.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Set;

import org.junit.jupiter.api.Test;

class RabbitMqTopologyTest {

    @Test
    void requiredExchangeConstantsAreDefined() {
        assertEquals("invoices.events", RabbitMqTopology.EVENTS_EXCHANGE);
        assertEquals("topic", RabbitMqTopology.EVENTS_EXCHANGE_TYPE);
    }

    @Test
    void requiredRoutingKeyConstantsAreDefined() {
        assertEquals("invoices.validated", RabbitMqTopology.ROUTING_VALIDATED);
        assertEquals("invoices.rejected", RabbitMqTopology.ROUTING_REJECTED);
        assertEquals("invoices.enriched", RabbitMqTopology.ROUTING_ENRICHED);
        assertEquals("invoices.retry", RabbitMqTopology.ROUTING_RETRY);
        assertEquals("invoices.failed", RabbitMqTopology.ROUTING_FAILED);
        assertEquals("invoices.pending_approval", RabbitMqTopology.ROUTING_PENDING_APPROVAL);
        assertEquals("invoices.approved", RabbitMqTopology.ROUTING_APPROVED);
        assertEquals("invoices.retry.ready", RabbitMqTopology.ROUTING_RETRY_READY);
    }

    @Test
    void requiredQueueConstantsAreDefined() {
        assertEquals("q.enrichment.validated", RabbitMqTopology.QUEUE_ENRICHMENT_VALIDATED);
        assertEquals("q.enrichment.retry.delay", RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_DELAY);
        assertEquals("q.enrichment.retry.ready", RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY);
        assertEquals("q.approval.enriched", RabbitMqTopology.QUEUE_APPROVAL_ENRICHED);
        assertEquals("q.approval-client.pending", RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING);
        assertEquals("q.aggregator.events", RabbitMqTopology.QUEUE_AGGREGATOR_EVENTS);
    }

    @Test
    void assignmentRoutingKeysAreUniqueAndDoNotIncludeRetryReady() {
        Set<String> assignmentRoutingKeys = Set.of(
                RabbitMqTopology.ROUTING_VALIDATED,
                RabbitMqTopology.ROUTING_REJECTED,
                RabbitMqTopology.ROUTING_ENRICHED,
                RabbitMqTopology.ROUTING_RETRY,
                RabbitMqTopology.ROUTING_FAILED,
                RabbitMqTopology.ROUTING_PENDING_APPROVAL,
                RabbitMqTopology.ROUTING_APPROVED);

        assertEquals(7, assignmentRoutingKeys.size());
        assertFalse(assignmentRoutingKeys.contains(RabbitMqTopology.ROUTING_RETRY_READY));
    }

    @Test
    void queueNamesAreUnique() {
        Set<String> queueNames = Set.of(
                RabbitMqTopology.QUEUE_ENRICHMENT_VALIDATED,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_DELAY,
                RabbitMqTopology.QUEUE_ENRICHMENT_RETRY_READY,
                RabbitMqTopology.QUEUE_APPROVAL_ENRICHED,
                RabbitMqTopology.QUEUE_APPROVAL_CLIENT_PENDING,
                RabbitMqTopology.QUEUE_AGGREGATOR_EVENTS);

        assertEquals(6, queueNames.size());
    }

    @Test
    void utilityClassCannotBeInstantiatedThroughPublicApi() {
        assertTrue(Modifier.isFinal(RabbitMqTopology.class.getModifiers()));
        assertEquals(0, RabbitMqTopology.class.getConstructors().length);

        Constructor<?>[] declaredConstructors = RabbitMqTopology.class.getDeclaredConstructors();
        assertEquals(1, declaredConstructors.length);
        assertTrue(Modifier.isPrivate(declaredConstructors[0].getModifiers()));
    }
}
