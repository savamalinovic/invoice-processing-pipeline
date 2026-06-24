package org.unibl.etf.invoice.generator.planning;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.generator.model.InvoiceScenario;

public final class InvoiceGenerationPlan {
    private final List<FileSpec> fileSpecs;

    public InvoiceGenerationPlan(List<FileSpec> fileSpecs) {
        Objects.requireNonNull(fileSpecs, "fileSpecs must not be null");
        this.fileSpecs = List.copyOf(fileSpecs);
        validate();
    }

    public List<FileSpec> getFileSpecs() {
        return Collections.unmodifiableList(fileSpecs);
    }

    public long uniqueInvoiceCount() {
        return fileSpecs.stream().filter(FileSpec::isUniqueInvoice).count();
    }

    @Override
    public String toString() {
        return "InvoiceGenerationPlan{fileCount=" + fileSpecs.size()
                + ", uniqueInvoiceCount=" + uniqueInvoiceCount()
                + '}';
    }

    private void validate() {
        Set<String> fileNames = new HashSet<>();
        Set<String> uniqueInvoiceIds = new HashSet<>();
        Set<String> earlierInvoiceIds = new HashSet<>();
        for (FileSpec fileSpec : fileSpecs) {
            if (!fileNames.add(fileSpec.getFileName())) {
                throw new IllegalArgumentException("Duplicate generated file name: " + fileSpec.getFileName());
            }
            if (fileSpec.isUniqueInvoice()) {
                if (!uniqueInvoiceIds.add(fileSpec.getInvoiceId().orElseThrow())) {
                    throw new IllegalArgumentException("Duplicate unique invoice ID: " + fileSpec.getInvoiceId().orElseThrow());
                }
                earlierInvoiceIds.add(fileSpec.getInvoiceId().orElseThrow());
            } else if (fileSpec.getDuplicateOf().isPresent()
                    && !earlierInvoiceIds.contains(fileSpec.getDuplicateOf().orElseThrow())) {
                throw new IllegalArgumentException("Duplicate file references an unknown earlier invoice ID");
            }
        }
    }

    public static final class FileSpec {
        private final int sequence;
        private final String fileName;
        private final String invoiceId;
        private final InvoiceScenario scenario;
        private final boolean uniqueInvoice;
        private final String duplicateOf;
        private final String expectedParserResult;
        private final String expectedValidatorResult;
        private final String expectedApprovalPath;
        private final String currency;
        private final BigDecimal sourceTotal;
        private final String notes;
        private final Invoice invoice;
        private final byte[] malformedBytes;

        private FileSpec(
                int sequence,
                String fileName,
                String invoiceId,
                InvoiceScenario scenario,
                boolean uniqueInvoice,
                String duplicateOf,
                String expectedParserResult,
                String expectedValidatorResult,
                String expectedApprovalPath,
                String currency,
                BigDecimal sourceTotal,
                String notes,
                Invoice invoice,
                byte[] malformedBytes) {
            this.sequence = sequence;
            this.fileName = requireNotBlank(fileName, "fileName");
            this.invoiceId = invoiceId;
            this.scenario = Objects.requireNonNull(scenario, "scenario must not be null");
            this.uniqueInvoice = uniqueInvoice;
            this.duplicateOf = duplicateOf;
            this.expectedParserResult = requireNotBlank(expectedParserResult, "expectedParserResult");
            this.expectedValidatorResult = requireNotBlank(expectedValidatorResult, "expectedValidatorResult");
            this.expectedApprovalPath = requireNotBlank(expectedApprovalPath, "expectedApprovalPath");
            this.currency = currency;
            this.sourceTotal = sourceTotal;
            this.notes = notes == null ? "" : notes;
            this.invoice = invoice;
            this.malformedBytes = malformedBytes == null ? null : malformedBytes.clone();
            validateSpec();
        }

        public static FileSpec invoiceFile(
                int sequence,
                String fileName,
                Invoice invoice,
                InvoiceScenario scenario,
                boolean uniqueInvoice,
                String duplicateOf,
                String expectedValidatorResult,
                String expectedApprovalPath,
                BigDecimal sourceTotal,
                String notes) {
            Objects.requireNonNull(invoice, "invoice must not be null");
            return new FileSpec(
                    sequence,
                    fileName,
                    invoice.getId(),
                    scenario,
                    uniqueInvoice,
                    duplicateOf,
                    "PARSES",
                    expectedValidatorResult,
                    expectedApprovalPath,
                    invoice.getCurrency(),
                    sourceTotal,
                    notes,
                    invoice,
                    null);
        }

        public static FileSpec malformedFile(int sequence, String fileName, byte[] content, String notes) {
            return new FileSpec(
                    sequence,
                    fileName,
                    null,
                    InvoiceScenario.MALFORMED_XML,
                    false,
                    null,
                    "REJECTED_BY_PARSER",
                    "NOT_APPLICABLE",
                    "NOT_APPLICABLE",
                    null,
                    null,
                    notes,
                    null,
                    content);
        }

        public int getSequence() {
            return sequence;
        }

        public String getFileName() {
            return fileName;
        }

        public Optional<String> getInvoiceId() {
            return Optional.ofNullable(invoiceId);
        }

        public InvoiceScenario getScenario() {
            return scenario;
        }

        public boolean isUniqueInvoice() {
            return uniqueInvoice;
        }

        public Optional<String> getDuplicateOf() {
            return Optional.ofNullable(duplicateOf);
        }

        public String getExpectedParserResult() {
            return expectedParserResult;
        }

        public String getExpectedValidatorResult() {
            return expectedValidatorResult;
        }

        public String getExpectedApprovalPath() {
            return expectedApprovalPath;
        }

        public Optional<String> getCurrency() {
            return Optional.ofNullable(currency);
        }

        public Optional<BigDecimal> getSourceTotal() {
            return Optional.ofNullable(sourceTotal);
        }

        public String getNotes() {
            return notes;
        }

        public Optional<Invoice> getInvoice() {
            return Optional.ofNullable(invoice);
        }

        public byte[] getMalformedBytes() {
            return malformedBytes == null ? null : malformedBytes.clone();
        }

        @Override
        public String toString() {
            return "FileSpec{"
                    + "sequence=" + sequence
                    + ", fileName='" + fileName + '\''
                    + ", invoiceId='" + invoiceId + '\''
                    + ", scenario=" + scenario
                    + ", uniqueInvoice=" + uniqueInvoice
                    + ", duplicateOf='" + duplicateOf + '\''
                    + ", expectedParserResult='" + expectedParserResult + '\''
                    + ", expectedValidatorResult='" + expectedValidatorResult + '\''
                    + ", expectedApprovalPath='" + expectedApprovalPath + '\''
                    + ", currency='" + currency + '\''
                    + ", sourceTotal=" + sourceTotal
                    + '}';
        }

        private void validateSpec() {
            if (sequence <= 0) {
                throw new IllegalArgumentException("sequence must be greater than zero");
            }
            if (scenario == InvoiceScenario.MALFORMED_XML) {
                if (invoice != null || malformedBytes == null || malformedBytes.length == 0) {
                    throw new IllegalArgumentException("Malformed file specs require bytes and no invoice");
                }
                return;
            }
            if (invoice == null || malformedBytes != null) {
                throw new IllegalArgumentException("Invoice file specs require invoice content only");
            }
            if (uniqueInvoice && (invoiceId == null || invoiceId.isBlank())) {
                throw new IllegalArgumentException("Unique invoice file specs require invoice IDs");
            }
            if (!uniqueInvoice && scenario != InvoiceScenario.DUPLICATE_ID) {
                throw new IllegalArgumentException("Non-unique invoice specs must be duplicate scenarios");
            }
            if (scenario == InvoiceScenario.DUPLICATE_ID && (duplicateOf == null || duplicateOf.isBlank())) {
                throw new IllegalArgumentException("Duplicate specs require duplicateOf");
            }
        }

        private static String requireNotBlank(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not be blank");
            }
            return value;
        }

        public static byte[] malformedText(String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
    }
}
