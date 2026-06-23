package org.unibl.etf.invoice.aggregator.processing;

import java.util.Objects;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;

public final class AggregationResult {
    private final AggregationOutcome outcome;
    private final AggregatedInvoiceRecord previousRecord;
    private final AggregatedInvoiceRecord currentRecord;

    public AggregationResult(
            AggregationOutcome outcome,
            AggregatedInvoiceRecord previousRecord,
            AggregatedInvoiceRecord currentRecord) {
        this.outcome = Objects.requireNonNull(outcome, "outcome must not be null");
        this.previousRecord = AggregatedInvoiceRecord.copyOf(previousRecord);
        this.currentRecord = AggregatedInvoiceRecord.copyOf(currentRecord);
    }

    public AggregationOutcome getOutcome() {
        return outcome;
    }

    public AggregatedInvoiceRecord getPreviousRecord() {
        return AggregatedInvoiceRecord.copyOf(previousRecord);
    }

    public AggregatedInvoiceRecord getCurrentRecord() {
        return AggregatedInvoiceRecord.copyOf(currentRecord);
    }

    @Override
    public String toString() {
        return "AggregationResult{"
                + "outcome=" + outcome
                + ", previousInvoiceId='" + invoiceId(previousRecord) + '\''
                + ", previousStatus=" + status(previousRecord)
                + ", previousVersion=" + version(previousRecord)
                + ", currentInvoiceId='" + invoiceId(currentRecord) + '\''
                + ", currentStatus=" + status(currentRecord)
                + ", currentVersion=" + version(currentRecord)
                + '}';
    }

    private static String invoiceId(AggregatedInvoiceRecord record) {
        return record == null ? null : record.getInvoiceId();
    }

    private static Object status(AggregatedInvoiceRecord record) {
        return record == null ? null : record.getStatus();
    }

    private static Long version(AggregatedInvoiceRecord record) {
        return record == null ? null : record.getVersion();
    }
}
