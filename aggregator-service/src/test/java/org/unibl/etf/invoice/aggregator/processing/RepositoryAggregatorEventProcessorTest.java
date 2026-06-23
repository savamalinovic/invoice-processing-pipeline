package org.unibl.etf.invoice.aggregator.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.aggregator.repository.AggregatedInvoiceRepository;
import org.unibl.etf.invoice.aggregator.repository.AggregatedInvoiceRepositoryException;
import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

class RepositoryAggregatorEventProcessorTest {
    @Test
    void returnsExactRepositoryResult() throws Exception {
        AggregationResult expected = new AggregationResult(AggregationOutcome.NO_CHANGE, null, null);
        RepositoryAggregatorEventProcessor processor = new RepositoryAggregatorEventProcessor(
                new StubRepository(expected, null));

        assertSame(expected, processor.process(new InvoiceEvent()));
    }

    @Test
    void retryableRepositoryFailuresRequestRequeue() {
        AggregatedInvoiceRepositoryException repositoryFailure = new AggregatedInvoiceRepositoryException(
                "redis unavailable",
                true);
        RepositoryAggregatorEventProcessor processor = new RepositoryAggregatorEventProcessor(
                new StubRepository(null, repositoryFailure));

        AggregatorEventProcessingException exception = assertThrows(
                AggregatorEventProcessingException.class,
                () -> processor.process(new InvoiceEvent()));

        assertTrue(exception.shouldRequeue());
        assertSame(repositoryFailure, exception.getCause());
    }

    @Test
    void invalidAggregationFailuresArePermanent() {
        AggregatedInvoiceRepositoryException repositoryFailure = new AggregatedInvoiceRepositoryException(
                "invalid event",
                new InvoiceAggregationException("messageId blank"),
                false);
        RepositoryAggregatorEventProcessor processor = new RepositoryAggregatorEventProcessor(
                new StubRepository(null, repositoryFailure));

        AggregatorEventProcessingException exception = assertThrows(
                AggregatorEventProcessingException.class,
                () -> processor.process(new InvoiceEvent()));

        assertFalse(exception.shouldRequeue());
        assertEquals(repositoryFailure, exception.getCause());
    }

    private static final class StubRepository implements AggregatedInvoiceRepository {
        private final AggregationResult result;
        private final AggregatedInvoiceRepositoryException exception;

        private StubRepository(AggregationResult result, AggregatedInvoiceRepositoryException exception) {
            this.result = result;
            this.exception = exception;
        }

        @Override
        public AggregationResult apply(InvoiceEvent event) throws AggregatedInvoiceRepositoryException {
            if (exception != null) {
                throw exception;
            }
            return result;
        }

        @Override
        public Optional<AggregatedInvoiceRecord> findById(String invoiceId) {
            return Optional.empty();
        }

        @Override
        public Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib) {
            return Optional.empty();
        }

        @Override
        public void close() {
        }
    }
}
