package org.unibl.etf.invoice.aggregator.messaging;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;

public final class AggregatorRoutingPolicy {
    private final Map<String, InvoiceStatus> expectedStatuses;

    public AggregatorRoutingPolicy() {
        Map<String, InvoiceStatus> mapping = new LinkedHashMap<>();
        mapping.put(RabbitMqTopology.ROUTING_VALIDATED, InvoiceStatus.VALIDATED);
        mapping.put(RabbitMqTopology.ROUTING_REJECTED, InvoiceStatus.REJECTED);
        mapping.put(RabbitMqTopology.ROUTING_ENRICHED, InvoiceStatus.ENRICHED);
        mapping.put(RabbitMqTopology.ROUTING_RETRY, InvoiceStatus.RETRY);
        mapping.put(RabbitMqTopology.ROUTING_FAILED, InvoiceStatus.FAILED);
        mapping.put(RabbitMqTopology.ROUTING_PENDING_APPROVAL, InvoiceStatus.PENDING_APPROVAL);
        mapping.put(RabbitMqTopology.ROUTING_APPROVED, InvoiceStatus.APPROVED);
        this.expectedStatuses = Map.copyOf(mapping);
    }

    public Optional<InvoiceStatus> expectedStatus(String routingKey) {
        if (routingKey == null || routingKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(expectedStatuses.get(routingKey));
    }

    public Collection<String> supportedRoutingKeys() {
        return expectedStatuses.keySet();
    }
}
