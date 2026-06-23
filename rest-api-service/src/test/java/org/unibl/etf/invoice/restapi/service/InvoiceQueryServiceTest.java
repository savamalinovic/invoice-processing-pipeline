package org.unibl.etf.invoice.restapi.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.restapi.api.model.ClientSummaryResponse;
import org.unibl.etf.invoice.restapi.api.model.InvoiceStatisticsResponse;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepository;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException.Category;

class InvoiceQueryServiceTest {
    private final FakeRepository repository = new FakeRepository();
    private final InvoiceQueryService service = new InvoiceQueryService(repository, 2);

    @Test
    void noStatusReturnsAllAndStatusValuesMapCaseInsensitively() {
        repository.records = List.of(record("INV-1", InvoiceStatus.APPROVED, BigDecimal.TEN));

        assertEquals(1, service.getInvoices(null).size());
        service.getInvoices(" APPROVED ");
        assertEquals(InvoiceStatus.APPROVED, repository.lastStatus);
        service.getInvoices("rejected");
        assertEquals(InvoiceStatus.REJECTED, repository.lastStatus);
        service.getInvoices("failed");
        assertEquals(InvoiceStatus.FAILED, repository.lastStatus);
        service.getInvoices("pending");
        assertEquals(InvoiceStatus.PENDING_APPROVAL, repository.lastStatus);
    }

    @Test
    void invalidStatusIsRejected() {
        assertThrows(InvalidRequestException.class, () -> service.getInvoices("retry"));
        assertThrows(InvalidRequestException.class, () -> service.getInvoices(" "));
    }

    @Test
    void invoiceLookupFoundMissingAndInvalid() {
        repository.records = List.of(record("INV-1", InvoiceStatus.APPROVED, BigDecimal.TEN));

        assertEquals("INV-1", service.getInvoice(" INV-1 ").getInvoiceId());
        assertThrows(RestResourceNotFoundException.class, () -> service.getInvoice("MISSING"));
        assertThrows(InvalidRequestException.class, () -> service.getInvoice(" "));
    }

    @Test
    void clientSummaryFoundMissingAndInvalidJib() {
        repository.summary = Optional.of(new ClientInvoiceSummary(
                "1234567890123",
                new BigDecimal("42.00"),
                1L,
                "INV-1",
                "2026-06-23T10:00:00Z"));

        ClientSummaryResponse response = service.getClientSummary("1234567890123");

        assertEquals(new BigDecimal("42.00"), response.getTotalBAM());
        repository.summary = Optional.empty();
        assertThrows(RestResourceNotFoundException.class, () -> service.getClientSummary("1234567890123"));
        assertThrows(InvalidRequestException.class, () -> service.getClientSummary("123"));
    }

    @Test
    void statisticsUseExactBigDecimalAndExcludeUnknownAmountsFromAverage() {
        repository.records = List.of(
                record("INV-1", InvoiceStatus.APPROVED, new BigDecimal("10.00")),
                record("INV-2", InvoiceStatus.REJECTED, null),
                record("INV-3", InvoiceStatus.APPROVED, new BigDecimal("20.00")));
        repository.pendingCount = 7L;

        InvoiceStatisticsResponse response = service.getStatistics();

        assertEquals(3L, response.getTotalInvoices());
        assertEquals(new BigDecimal("30.00"), response.getTotalBAM());
        assertEquals(new BigDecimal("15.00"), response.getAverageBAM());
        assertEquals(7L, response.getPendingCount());
    }

    @Test
    void statisticsReturnZeroAverageWithScaleWhenNoAmountsAreKnown() {
        repository.records = List.of(record("INV-1", InvoiceStatus.REJECTED, null));

        InvoiceStatisticsResponse response = service.getStatistics();

        assertEquals(new BigDecimal("0.00"), response.getAverageBAM());
    }

    @Test
    void zeroOrNegativeAmountsAreCorruptData() {
        repository.records = List.of(record("INV-1", InvoiceStatus.APPROVED, BigDecimal.ZERO));
        assertThrows(CorruptProjectionException.class, service::getStatistics);

        repository.records = List.of(record("INV-1", InvoiceStatus.APPROVED, new BigDecimal("-0.01")));
        assertThrows(CorruptProjectionException.class, service::getStatistics);
    }

    @Test
    void repositoryUnavailableClassificationIsPreserved() {
        repository.failure = new InvoiceQueryRepositoryException("unavailable", Category.UNAVAILABLE);

        assertThrows(RestServiceUnavailableException.class, () -> service.getInvoices(null));
    }

    private static AggregatedInvoiceRecord record(String id, InvoiceStatus status, BigDecimal totalBam) {
        Invoice invoice = new Invoice(
                id,
                new Client("Client", "1234567890123", "client@example.test"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(),
                totalBam,
                totalBam == null ? null : RateSource.API);
        return new AggregatedInvoiceRecord(
                id,
                invoice,
                status,
                List.of(),
                null,
                0,
                "message-" + id,
                "2026-06-23T10:00:00Z",
                "2026-06-23T10:00:01Z",
                1L);
    }

    private static final class FakeRepository implements InvoiceQueryRepository {
        private List<AggregatedInvoiceRecord> records = new ArrayList<>();
        private Optional<ClientInvoiceSummary> summary = Optional.empty();
        private long pendingCount;
        private InvoiceStatus lastStatus;
        private InvoiceQueryRepositoryException failure;

        @Override
        public List<AggregatedInvoiceRecord> findAll() throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return records;
        }

        @Override
        public List<AggregatedInvoiceRecord> findByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException {
            failIfNeeded();
            lastStatus = status;
            return records.stream().filter(record -> record.getStatus() == status).toList();
        }

        @Override
        public Optional<AggregatedInvoiceRecord> findById(String invoiceId) throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return records.stream().filter(record -> record.getInvoiceId().equals(invoiceId)).findFirst();
        }

        @Override
        public Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib)
                throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return summary;
        }

        @Override
        public long countByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException {
            failIfNeeded();
            assertTrue(status == InvoiceStatus.PENDING_APPROVAL);
            return pendingCount;
        }

        @Override
        public void close() {
        }

        private void failIfNeeded() throws InvoiceQueryRepositoryException {
            if (failure != null) {
                throw failure;
            }
        }
    }
}
