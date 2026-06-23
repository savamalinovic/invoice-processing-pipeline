package org.unibl.etf.invoice.restapi.service;

import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;

public final class PublicInvoiceStatus {
    private static final Logger LOGGER = LoggerFactory.getLogger(PublicInvoiceStatus.class);

    private PublicInvoiceStatus() {
    }

    public static InvoiceStatus fromPublicValue(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.isBlank()) {
            LOGGER.warn("Invalid public invoice status reason=blank");
            throw new InvalidRequestException("Unsupported status filter");
        }
        InvoiceStatus mapped = switch (normalized.toLowerCase(Locale.ROOT)) {
            case "approved" -> InvoiceStatus.APPROVED;
            case "rejected" -> InvoiceStatus.REJECTED;
            case "failed" -> InvoiceStatus.FAILED;
            case "pending" -> InvoiceStatus.PENDING_APPROVAL;
            default -> null;
        };
        if (mapped == null) {
            LOGGER.warn("Invalid public invoice status value={}", normalized);
            throw new InvalidRequestException("Unsupported status filter");
        }
        LOGGER.debug("Public status mapped publicStatus={} internalStatus={}", normalized, mapped);
        return mapped;
    }
}
