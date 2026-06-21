package org.unibl.etf.invoice.common.tcp;

import java.io.Serializable;
import java.util.Objects;

public class InvoiceAcknowledgment implements Serializable {
    private static final long serialVersionUID = 1L;

    private final InvoiceAckStatus status;
    private final String filename;
    private final String message;

    public InvoiceAcknowledgment(InvoiceAckStatus status, String filename) {
        this(status, filename, null);
    }

    public InvoiceAcknowledgment(InvoiceAckStatus status, String filename, String message) {
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("filename must not be null or blank");
        }

        this.status = status;
        this.filename = filename.trim();
        this.message = normalizeMessage(message);
    }

    public static InvoiceAcknowledgment accepted(String filename) {
        return accepted(filename, null);
    }

    public static InvoiceAcknowledgment accepted(String filename, String message) {
        return new InvoiceAcknowledgment(InvoiceAckStatus.ACCEPTED, filename, message);
    }

    public static InvoiceAcknowledgment rejected(String filename, String message) {
        return new InvoiceAcknowledgment(InvoiceAckStatus.REJECTED, filename, message);
    }

    public InvoiceAckStatus getStatus() {
        return status;
    }

    public String getFilename() {
        return filename;
    }

    public String getMessage() {
        return message;
    }

    private static String normalizeMessage(String message) {
        if (message == null) {
            return null;
        }
        String trimmed = message.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof InvoiceAcknowledgment that)) {
            return false;
        }
        return status == that.status
                && Objects.equals(filename, that.filename)
                && Objects.equals(message, that.message);
    }

    @Override
    public int hashCode() {
        return Objects.hash(status, filename, message);
    }

    @Override
    public String toString() {
        return "InvoiceAcknowledgment{"
                + "status=" + status
                + ", filename='" + filename + '\''
                + ", messageLength=" + (message == null ? 0 : message.length())
                + '}';
    }
}
