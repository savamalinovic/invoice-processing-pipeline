package org.unibl.etf.invoice.enrichment.messaging;

public interface ValidatedInvoiceConsumer extends AutoCloseable {
    void start() throws InvoiceConsumerException;

    @Override
    void close();
}
