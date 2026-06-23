package org.unibl.etf.invoice.aggregator.processing;

import java.util.Objects;

import org.unibl.etf.invoice.aggregator.repository.AggregatedInvoiceRepository;
import org.unibl.etf.invoice.aggregator.repository.AggregatedInvoiceRepositoryException;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

public final class RepositoryAggregatorEventProcessor implements AggregatorEventProcessor {
    private final AggregatedInvoiceRepository repository;

    public RepositoryAggregatorEventProcessor(AggregatedInvoiceRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    public AggregationResult process(InvoiceEvent event) throws AggregatorEventProcessingException {
        try {
            return repository.apply(event);
        } catch (AggregatedInvoiceRepositoryException e) {
            throw new AggregatorEventProcessingException(
                    "Aggregator repository processing failed",
                    e,
                    shouldRequeue(e));
        }
    }

    private static boolean shouldRequeue(AggregatedInvoiceRepositoryException exception) {
        return exception.isRetryable();
    }
}
