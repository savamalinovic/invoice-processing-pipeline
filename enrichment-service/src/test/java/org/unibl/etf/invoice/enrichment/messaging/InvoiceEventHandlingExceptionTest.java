package org.unibl.etf.invoice.enrichment.messaging;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class InvoiceEventHandlingExceptionTest {

    @Test
    void requeueTrueIsPreserved() {
        InvoiceEventHandlingException exception = new InvoiceEventHandlingException("temporary", true);

        assertTrue(exception.shouldRequeue());
    }

    @Test
    void requeueFalseIsPreserved() {
        InvoiceEventHandlingException exception = new InvoiceEventHandlingException("permanent", false);

        assertFalse(exception.shouldRequeue());
    }

    @Test
    void causeIsPreserved() {
        RuntimeException cause = new RuntimeException("redis down");

        InvoiceEventHandlingException exception = new InvoiceEventHandlingException("temporary", cause, true);

        assertSame(cause, exception.getCause());
        assertTrue(exception.shouldRequeue());
    }
}
