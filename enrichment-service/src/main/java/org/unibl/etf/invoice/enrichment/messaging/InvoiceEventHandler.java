package org.unibl.etf.invoice.enrichment.messaging;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;

@FunctionalInterface
public interface InvoiceEventHandler {
    void handle(InvoiceEvent event) throws InvoiceEventHandlingException;
}
