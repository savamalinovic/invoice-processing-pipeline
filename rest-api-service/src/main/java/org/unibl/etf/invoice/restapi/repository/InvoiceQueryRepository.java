package org.unibl.etf.invoice.restapi.repository;

import java.util.List;
import java.util.Optional;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;

public interface InvoiceQueryRepository extends AutoCloseable {
    List<AggregatedInvoiceRecord> findAll() throws InvoiceQueryRepositoryException;

    List<AggregatedInvoiceRecord> findByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException;

    Optional<AggregatedInvoiceRecord> findById(String invoiceId) throws InvoiceQueryRepositoryException;

    Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib) throws InvoiceQueryRepositoryException;

    long countByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException;

    @Override
    void close();
}
