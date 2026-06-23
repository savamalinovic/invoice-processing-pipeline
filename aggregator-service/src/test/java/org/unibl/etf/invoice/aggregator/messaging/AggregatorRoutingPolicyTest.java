package org.unibl.etf.invoice.aggregator.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;

class AggregatorRoutingPolicyTest {
    private final AggregatorRoutingPolicy policy = new AggregatorRoutingPolicy();

    @Test
    void mapsOnlyLifecycleRoutingKeysToExpectedStatuses() {
        assertEquals(InvoiceStatus.VALIDATED, policy.expectedStatus(RabbitMqTopology.ROUTING_VALIDATED).orElseThrow());
        assertEquals(InvoiceStatus.REJECTED, policy.expectedStatus(RabbitMqTopology.ROUTING_REJECTED).orElseThrow());
        assertEquals(InvoiceStatus.ENRICHED, policy.expectedStatus(RabbitMqTopology.ROUTING_ENRICHED).orElseThrow());
        assertEquals(InvoiceStatus.RETRY, policy.expectedStatus(RabbitMqTopology.ROUTING_RETRY).orElseThrow());
        assertEquals(InvoiceStatus.FAILED, policy.expectedStatus(RabbitMqTopology.ROUTING_FAILED).orElseThrow());
        assertEquals(
                InvoiceStatus.PENDING_APPROVAL,
                policy.expectedStatus(RabbitMqTopology.ROUTING_PENDING_APPROVAL).orElseThrow());
        assertEquals(InvoiceStatus.APPROVED, policy.expectedStatus(RabbitMqTopology.ROUTING_APPROVED).orElseThrow());

        assertFalse(policy.expectedStatus(RabbitMqTopology.ROUTING_RETRY_READY).isPresent());
        assertFalse(policy.expectedStatus("invoices.#").isPresent());
        assertFalse(policy.expectedStatus(null).isPresent());
        assertFalse(policy.expectedStatus("   ").isPresent());
    }

    @Test
    void supportedRoutingKeysAreImmutable() {
        assertTrue(policy.supportedRoutingKeys().contains(RabbitMqTopology.ROUTING_APPROVED));
        assertFalse(policy.supportedRoutingKeys().contains(RabbitMqTopology.ROUTING_RETRY_READY));
        assertEquals(7, policy.supportedRoutingKeys().size());
    }
}
