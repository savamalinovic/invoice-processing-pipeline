package org.unibl.etf.invoice.enrichment.messaging;

public interface RetryReadyInvoiceConsumer extends AutoCloseable {
    void start() throws InvoiceConsumerException;

    @Override
    void close();
}
