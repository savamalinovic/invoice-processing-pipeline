package org.unibl.etf.invoice.parser.xml;

public class InvoiceXmlParsingException extends Exception {
    public InvoiceXmlParsingException(String message) {
        super(message);
    }

    public InvoiceXmlParsingException(String message, Throwable cause) {
        super(message, cause);
    }
}
