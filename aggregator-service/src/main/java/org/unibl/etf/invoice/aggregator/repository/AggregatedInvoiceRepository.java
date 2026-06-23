package org.unibl.etf.invoice.aggregator.repository;

import java.util.Optional;

import org.unibl.etf.invoice.aggregator.processing.AggregationResult;
import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public interface AggregatedInvoiceRepository extends AutoCloseable {
    AggregationResult apply(InvoiceEvent event) throws AggregatedInvoiceRepositoryException;

    Optional<AggregatedInvoiceRecord> findById(String invoiceId) throws AggregatedInvoiceRepositoryException;

    Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib) throws AggregatedInvoiceRepositoryException;

    @Override
    void close();
}
