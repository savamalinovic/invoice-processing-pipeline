package org.unibl.etf.invoice.generator;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;

public final class InvoiceGenerationResult {
    private final int totalFiles;
    private final int uniqueInvoiceCount;
    private final int autoApprovalCount;
    private final int pendingApprovalCount;
    private final int invalidCount;
    private final int duplicateFileCount;
    private final int malformedFileCount;
    private final Path outputDirectory;
    private final Path manifestPath;
    private final Duration generationDuration;

    public InvoiceGenerationResult(
            int totalFiles,
            int uniqueInvoiceCount,
            int autoApprovalCount,
            int pendingApprovalCount,
            int invalidCount,
            int duplicateFileCount,
            int malformedFileCount,
            Path outputDirectory,
            Path manifestPath,
            Duration generationDuration) {
        this.totalFiles = requireZeroOrPositive(totalFiles, "totalFiles");
        this.uniqueInvoiceCount = requireZeroOrPositive(uniqueInvoiceCount, "uniqueInvoiceCount");
        this.autoApprovalCount = requireZeroOrPositive(autoApprovalCount, "autoApprovalCount");
        this.pendingApprovalCount = requireZeroOrPositive(pendingApprovalCount, "pendingApprovalCount");
        this.invalidCount = requireZeroOrPositive(invalidCount, "invalidCount");
        this.duplicateFileCount = requireZeroOrPositive(duplicateFileCount, "duplicateFileCount");
        this.malformedFileCount = requireZeroOrPositive(malformedFileCount, "malformedFileCount");
        this.outputDirectory = Objects.requireNonNull(outputDirectory, "outputDirectory must not be null");
        this.manifestPath = Objects.requireNonNull(manifestPath, "manifestPath must not be null");
        this.generationDuration = Objects.requireNonNull(generationDuration, "generationDuration must not be null");
        validateCounts();
    }

    public int getTotalFiles() {
        return totalFiles;
    }

    public int getUniqueInvoiceCount() {
        return uniqueInvoiceCount;
    }

    public int getAutoApprovalCount() {
        return autoApprovalCount;
    }

    public int getPendingApprovalCount() {
        return pendingApprovalCount;
    }

    public int getInvalidCount() {
        return invalidCount;
    }

    public int getDuplicateFileCount() {
        return duplicateFileCount;
    }

    public int getMalformedFileCount() {
        return malformedFileCount;
    }

    public Path getOutputDirectory() {
        return outputDirectory;
    }

    public Path getManifestPath() {
        return manifestPath;
    }

    public Duration getGenerationDuration() {
        return generationDuration;
    }

    @Override
    public String toString() {
        return "InvoiceGenerationResult{"
                + "totalFiles=" + totalFiles
                + ", uniqueInvoiceCount=" + uniqueInvoiceCount
                + ", autoApprovalCount=" + autoApprovalCount
                + ", pendingApprovalCount=" + pendingApprovalCount
                + ", invalidCount=" + invalidCount
                + ", duplicateFileCount=" + duplicateFileCount
                + ", malformedFileCount=" + malformedFileCount
                + ", outputDirectory=" + outputDirectory
                + ", manifestPath=" + manifestPath
                + ", generationDuration=" + generationDuration
                + '}';
    }

    private void validateCounts() {
        if (uniqueInvoiceCount + duplicateFileCount + malformedFileCount != totalFiles) {
            throw new IllegalArgumentException("totalFiles must equal unique, duplicate and malformed file counts");
        }
        if (autoApprovalCount + pendingApprovalCount + invalidCount != uniqueInvoiceCount) {
            throw new IllegalArgumentException("uniqueInvoiceCount must equal auto, pending and invalid counts");
        }
    }

    private static int requireZeroOrPositive(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be zero or greater");
        }
        return value;
    }
}
