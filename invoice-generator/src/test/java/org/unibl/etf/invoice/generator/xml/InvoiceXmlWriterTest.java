package org.unibl.etf.invoice.generator.xml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

class InvoiceXmlWriterTest {
    private final InvoiceXmlWriter writer = new InvoiceXmlWriter();

    @Test
    void writesExpectedParserSchemaWithUtf8AndEscaping() throws Exception {
        Invoice invoice = new Invoice(
                "INV-XML-1",
                new Client("Čelik & Špedicija", "9000000000001", "client@example.test"),
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(
                        new InvoiceItem("Licenca <standard>", new BigDecimal("2.50"), new BigDecimal("10.00")),
                        new InvoiceItem("Podrška & održavanje", BigDecimal.ONE, new BigDecimal("75.25"))),
                new BigDecimal("123.45"),
                org.unibl.etf.invoice.common.model.RateSource.API);

        byte[] xml = write(invoice);
        String text = new String(xml, StandardCharsets.UTF_8);
        Document document = parse(xml);

        assertTrue(text.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"));
        assertEquals("invoice", document.getDocumentElement().getTagName());
        assertEquals("INV-XML-1", textOf(document.getDocumentElement(), "id"));
        assertEquals("Čelik & Špedicija", textOf((Element) document.getElementsByTagName("client").item(0), "name"));
        assertEquals("2.50", textOf((Element) document.getElementsByTagName("item").item(0), "quantity"));
        assertEquals("10.00", textOf((Element) document.getElementsByTagName("item").item(0), "unitPrice"));
        assertTrue(text.contains("Licenca &lt;standard&gt;"));
        assertFalse(text.contains("totalBam"));
        assertFalse(text.contains("rateSource"));
    }

    @Test
    void writesEmptyItemsElementWhenInvoiceHasNoItems() throws Exception {
        Invoice invoice = new Invoice(
                "INV-EMPTY",
                new Client("Client", "9000000000001", "client@example.test"),
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(),
                null,
                null);

        Document document = parse(write(invoice));

        assertEquals(1, document.getElementsByTagName("items").getLength());
        assertEquals(0, document.getElementsByTagName("item").getLength());
    }

    @Test
    void wrapsOutputStreamFailure() {
        Invoice invoice = new Invoice(
                "INV-FAIL",
                new Client("Client", "9000000000001", "client@example.test"),
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(new InvoiceItem("Item", BigDecimal.ONE, BigDecimal.ONE)),
                null,
                null);

        assertThrows(InvoiceXmlWritingException.class, () -> writer.write(invoice, new FailingOutputStream()));
    }

    @Test
    void doesNotMutateInputModel() throws Exception {
        Invoice invoice = new Invoice(
                "INV-STABLE",
                new Client("Client", "9000000000001", "client@example.test"),
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(new InvoiceItem("Item", new BigDecimal("1.00"), new BigDecimal("2.00"))),
                null,
                null);
        Invoice before = new Invoice(
                invoice.getId(),
                new Client(invoice.getClient().getName(), invoice.getClient().getJib(), invoice.getClient().getEmail()),
                invoice.getDate(),
                invoice.getCurrency(),
                invoice.getItems(),
                invoice.getTotalBam(),
                invoice.getRateSource());

        write(invoice);

        assertEquals(before, invoice);
    }

    private byte[] write(Invoice invoice) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writer.write(invoice, output);
        return output.toByteArray();
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(xml));
    }

    private static String textOf(Element parent, String name) {
        return parent.getElementsByTagName(name).item(0).getTextContent();
    }

    private static final class FailingOutputStream extends OutputStream {
        @Override
        public void write(int b) throws IOException {
            throw new IOException("boom");
        }
    }
}
