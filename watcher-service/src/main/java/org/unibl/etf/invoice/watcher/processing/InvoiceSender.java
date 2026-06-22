package org.unibl.etf.invoice.watcher.processing;

import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.watcher.tcp.ParserCommunicationException;

@FunctionalInterface
public interface InvoiceSender {
    InvoiceAcknowledgment send(String filename, byte[] xmlContent) throws ParserCommunicationException;
}
