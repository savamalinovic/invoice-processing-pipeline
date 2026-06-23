package org.unibl.etf.invoice.restapi.repository;

public class InvoiceQueryRepositoryException extends Exception {
    private static final long serialVersionUID = 1L;

    private final Category category;

    public InvoiceQueryRepositoryException(String message, Category category) {
        super(message);
        this.category = requireCategory(category);
    }

    public InvoiceQueryRepositoryException(String message, Throwable cause, Category category) {
        super(message, cause);
        this.category = requireCategory(category);
    }

    public Category getCategory() {
        return category;
    }

    private static Category requireCategory(Category category) {
        if (category == null) {
            throw new IllegalArgumentException("category must not be null");
        }
        return category;
    }

    public enum Category {
        UNAVAILABLE,
        CORRUPT_DATA,
        INVALID_ARGUMENT
    }
}
