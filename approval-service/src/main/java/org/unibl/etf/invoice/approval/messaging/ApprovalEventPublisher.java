package org.unibl.etf.invoice.approval.messaging;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public interface ApprovalEventPublisher extends AutoCloseable {
    void start() throws ApprovalEventPublishingException;

    void publish(String routingKey, InvoiceEvent event) throws ApprovalEventPublishingException;

    @Override
    void close();
}
