package org.unibl.etf.invoice.restapi.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.restapi.api.model.ClientSummaryResponse;
import org.unibl.etf.invoice.restapi.api.model.InvoiceStatisticsResponse;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepository;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException;

public final class InvoiceQueryService {
    private static final Logger LOGGER = LoggerFactory.getLogger(InvoiceQueryService.class);
    private static final int MAX_INVOICE_ID_LENGTH = 128;
    private static final Pattern JIB_PATTERN = Pattern.compile("\\d{13}");

    private final InvoiceQueryRepository repository;
    private final int averageScale;

    public InvoiceQueryService(InvoiceQueryRepository repository, int averageScale) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        if (averageScale < 0 || averageScale > 10) {
            throw new IllegalArgumentException("averageScale must be between 0 and 10");
        }
        this.averageScale = averageScale;
    }

    public List<AggregatedInvoiceRecord> getInvoices(String publicStatus) {
        InvoiceStatus status = PublicInvoiceStatus.fromPublicValue(publicStatus);
        try {
            return status == null ? repository.findAll() : repository.findByStatus(status);
        } catch (InvoiceQueryRepositoryException e) {
            throw serviceException(e);
        }
    }

    public AggregatedInvoiceRecord getInvoice(String invoiceId) {
        String normalizedInvoiceId = normalizeInvoiceId(invoiceId);
        try {
            Optional<AggregatedInvoiceRecord> record = repository.findById(normalizedInvoiceId);
            return record.orElseThrow(() -> new RestResourceNotFoundException("Invoice not found"));
        } catch (InvoiceQueryRepositoryException e) {
            throw serviceException(e);
        }
    }

    public ClientSummaryResponse getClientSummary(String jib) {
        String normalizedJib = normalizeJib(jib);
        try {
            Optional<ClientInvoiceSummary> summary = repository.findClientSummaryByJib(normalizedJib);
            return summary.map(ClientSummaryResponse::from)
                    .orElseThrow(() -> new RestResourceNotFoundException("Client summary not found"));
        } catch (InvoiceQueryRepositoryException e) {
            throw serviceException(e);
        }
    }

    public InvoiceStatisticsResponse getStatistics() {
        try {
            List<AggregatedInvoiceRecord> records = repository.findAll();
            BigDecimal totalBam = BigDecimal.ZERO;
            long amountBearingRecords = 0;
            for (AggregatedInvoiceRecord record : records) {
                Invoice invoice = record == null ? null : record.getInvoice();
                BigDecimal total = invoice == null ? null : invoice.getTotalBam();
                if (total == null) {
                    continue;
                }
                if (total.compareTo(BigDecimal.ZERO) <= 0) {
                    LOGGER.error("Corrupt aggregated data reason=non-positive-total-bam invoiceId={}",
                            record.getInvoiceId());
                    throw new CorruptProjectionException("Corrupt aggregated invoice amount");
                }
                totalBam = totalBam.add(total);
                amountBearingRecords++;
            }
            BigDecimal average = amountBearingRecords == 0
                    ? BigDecimal.ZERO.setScale(averageScale, RoundingMode.HALF_UP)
                    : totalBam.divide(BigDecimal.valueOf(amountBearingRecords), averageScale, RoundingMode.HALF_UP);
            long pendingCount = repository.countByStatus(InvoiceStatus.PENDING_APPROVAL);
            LOGGER.info(
                    "Invoice statistics calculated totalInvoices={} amountBearingRecords={} pendingCount={}",
                    records.size(),
                    amountBearingRecords,
                    pendingCount);
            LOGGER.debug("Invoice statistics amount-bearing record count={}", amountBearingRecords);
            return new InvoiceStatisticsResponse(records.size(), totalBam, average, pendingCount);
        } catch (InvoiceQueryRepositoryException e) {
            throw serviceException(e);
        }
    }

    private static String normalizeInvoiceId(String invoiceId) {
        if (invoiceId == null) {
            LOGGER.warn("Invalid invoice ID reason=null");
            throw new InvalidRequestException("Invoice ID must not be blank");
        }
        String normalized = invoiceId.trim();
        if (normalized.isBlank()) {
            LOGGER.warn("Invalid invoice ID reason=blank");
            throw new InvalidRequestException("Invoice ID must not be blank");
        }
        if (normalized.length() > MAX_INVOICE_ID_LENGTH || containsControlCharacter(normalized)) {
            LOGGER.warn("Invalid invoice ID reason=unreasonable");
            throw new InvalidRequestException("Invoice ID is invalid");
        }
        return normalized;
    }

    private static String normalizeJib(String jib) {
        if (jib == null) {
            LOGGER.warn("Invalid JIB reason=null");
            throw new InvalidRequestException("JIB must contain exactly 13 decimal digits");
        }
        String normalized = jib.trim();
        if (!JIB_PATTERN.matcher(normalized).matches()) {
            LOGGER.warn("Invalid JIB reason=format");
            throw new InvalidRequestException("JIB must contain exactly 13 decimal digits");
        }
        return normalized;
    }

    private static boolean containsControlCharacter(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static RestApiServiceException serviceException(InvoiceQueryRepositoryException e) {
        return switch (e.getCategory()) {
            case INVALID_ARGUMENT -> new InvalidRequestException("Invalid request", e);
            case UNAVAILABLE -> new RestServiceUnavailableException("Invoice data is temporarily unavailable", e);
            case CORRUPT_DATA -> new CorruptProjectionException("Stored invoice projection is corrupt", e);
        };
    }
}
