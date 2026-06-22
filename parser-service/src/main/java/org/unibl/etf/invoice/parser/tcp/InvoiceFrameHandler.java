package org.unibl.etf.invoice.parser.tcp;

import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;

@FunctionalInterface
public interface InvoiceFrameHandler {
    InvoiceAcknowledgment handle(InvoiceTransferFrame frame) throws InvoiceHandlingException;
}
