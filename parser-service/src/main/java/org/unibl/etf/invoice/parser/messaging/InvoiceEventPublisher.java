package org.unibl.etf.invoice.parser.messaging;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public interface InvoiceEventPublisher extends AutoCloseable {
    void start() throws InvoicePublishingException;

    void publish(String routingKey, InvoiceEvent event) throws InvoicePublishingException;

    @Override
    void close();
}
