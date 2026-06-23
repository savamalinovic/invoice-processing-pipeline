package org.unibl.etf.invoice.approval.messaging;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

@FunctionalInterface
public interface EnrichedInvoiceHandler {
    void handle(InvoiceEvent event) throws ApprovalEventHandlingException;
}
