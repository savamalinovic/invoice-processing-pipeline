package org.unibl.etf.invoice.approval.messaging;

public interface EnrichedInvoiceConsumer extends AutoCloseable {
    void start() throws ApprovalConsumerException;

    @Override
    void close();
}
