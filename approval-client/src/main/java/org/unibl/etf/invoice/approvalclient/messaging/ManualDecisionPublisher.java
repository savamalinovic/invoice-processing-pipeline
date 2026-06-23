package org.unibl.etf.invoice.approvalclient.messaging;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public interface ManualDecisionPublisher extends AutoCloseable {
    void start() throws ManualDecisionPublishingException;

    void publish(String routingKey, InvoiceEvent event) throws ManualDecisionPublishingException;

    @Override
    void close();
}
