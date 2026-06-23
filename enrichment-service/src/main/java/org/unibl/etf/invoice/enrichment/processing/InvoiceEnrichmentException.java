package org.unibl.etf.invoice.enrichment.processing;

public class InvoiceEnrichmentException extends Exception {
    private static final long serialVersionUID = 1L;

    public InvoiceEnrichmentException(String message) {
        super(message);
    }

    public InvoiceEnrichmentException(String message, Throwable cause) {
        super(message, cause);
    }
}
