package org.unibl.etf.invoice.enrichment.messaging;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public interface EnrichmentEventPublisher extends AutoCloseable {
    void start() throws InvoiceEventPublishingException;

    void publish(String routingKey, InvoiceEvent event) throws InvoiceEventPublishingException;

    @Override
    void close();
}
