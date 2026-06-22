package org.unibl.etf.invoice.parser.redis;

public interface InvoiceDeduplicationStore extends AutoCloseable {
    boolean tryRegister(String invoiceId) throws InvoiceDeduplicationException;

    void remove(String invoiceId) throws InvoiceDeduplicationException;

    @Override
    void close();
}
