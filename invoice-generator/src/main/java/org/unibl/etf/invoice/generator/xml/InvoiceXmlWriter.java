package org.unibl.etf.invoice.generator.xml;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;

public final class InvoiceXmlWriter {
    public void write(Invoice invoice, OutputStream output) throws InvoiceXmlWritingException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        Objects.requireNonNull(output, "output must not be null");

        XMLOutputFactory factory = XMLOutputFactory.newFactory();
        XMLStreamWriter writer = null;
        try {
            writer = factory.createXMLStreamWriter(output, StandardCharsets.UTF_8.name());
            writer.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
            writer.writeCharacters("\n");
            writer.writeStartElement("invoice");
            writeSimpleElement(writer, "id", invoice.getId());
            writeClient(writer, invoice.getClient());
            writeSimpleElement(writer, "date", invoice.getDate() == null ? null : invoice.getDate().toString());
            writeSimpleElement(writer, "currency", invoice.getCurrency());
            writeItems(writer, invoice);
            writer.writeCharacters("\n");
            writer.writeEndElement();
            writer.writeCharacters("\n");
            writer.writeEndDocument();
            writer.flush();
        } catch (XMLStreamException e) {
            throw new InvoiceXmlWritingException("Could not write invoice XML", e);
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (XMLStreamException e) {
                    throw new InvoiceXmlWritingException("Could not close invoice XML writer", e);
                }
            }
        }
    }

    private static void writeClient(XMLStreamWriter writer, Client client) throws XMLStreamException {
        writer.writeCharacters("\n    ");
        writer.writeStartElement("client");
        if (client != null) {
            writeSimpleElement(writer, "name", client.getName(), 2);
            writeSimpleElement(writer, "jib", client.getJib(), 2);
            writeSimpleElement(writer, "email", client.getEmail(), 2);
        }
        writer.writeCharacters("\n    ");
        writer.writeEndElement();
    }

    private static void writeItems(XMLStreamWriter writer, Invoice invoice) throws XMLStreamException {
        writer.writeCharacters("\n    ");
        writer.writeStartElement("items");
        for (InvoiceItem item : invoice.getItems()) {
            writer.writeCharacters("\n        ");
            writer.writeStartElement("item");
            if (item != null) {
                writeSimpleElement(writer, "description", item.getDescription(), 3);
                writeSimpleElement(writer, "quantity", decimalText(item.getQuantity()), 3);
                writeSimpleElement(writer, "unitPrice", decimalText(item.getUnitPrice()), 3);
            }
            writer.writeCharacters("\n        ");
            writer.writeEndElement();
        }
        writer.writeCharacters("\n    ");
        writer.writeEndElement();
    }

    private static void writeSimpleElement(XMLStreamWriter writer, String name, String value) throws XMLStreamException {
        writeSimpleElement(writer, name, value, 1);
    }

    private static void writeSimpleElement(XMLStreamWriter writer, String name, String value, int indent)
            throws XMLStreamException {
        writer.writeCharacters("\n" + "    ".repeat(indent));
        writer.writeStartElement(name);
        if (value != null) {
            writer.writeCharacters(value);
        }
        writer.writeEndElement();
    }

    private static String decimalText(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
