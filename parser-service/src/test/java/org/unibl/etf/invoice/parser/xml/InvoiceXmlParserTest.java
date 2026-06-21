package org.unibl.etf.invoice.parser.xml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;

class InvoiceXmlParserTest {
    private final InvoiceXmlParser parser = new InvoiceXmlParser();

    @Test
    void parsesSampleInvoiceResource() throws Exception {
        Invoice invoice = parser.parse(resourceBytes("invoices/valid-sample.xml"));

        assertEquals("INV-2026-001", invoice.getId());
        assertEquals("ETF", invoice.getClient().getName());
        assertEquals("1234567891012", invoice.getClient().getJib());
        assertEquals("fakture@etf.com", invoice.getClient().getEmail());
        assertEquals(LocalDate.of(2026, 6, 21), invoice.getDate());
        assertEquals("BAM", invoice.getCurrency());
        assertNull(invoice.getTotalBam());
        assertNull(invoice.getRateSource());
    }

    @Test
    void parsesTwoItemsInOriginalOrderWithExactBigDecimalValues() throws Exception {
        Invoice invoice = parser.parse(resourceBytes("invoices/valid-sample.xml"));

        assertEquals(2, invoice.getItems().size());

        InvoiceItem first = invoice.getItems().get(0);
        assertEquals("Software license", first.getDescription());
        assertEquals(new BigDecimal("2.50"), first.getQuantity());
        assertEquals(new BigDecimal("100.25"), first.getUnitPrice());

        InvoiceItem second = invoice.getItems().get(1);
        assertEquals("Support", second.getDescription());
        assertEquals(new BigDecimal("1"), second.getQuantity());
        assertEquals(new BigDecimal("50.00"), second.getUnitPrice());
    }

    @Test
    void trimsSurroundingWhitespace() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <id>  INV-TRIM  </id>
                    <client>
                        <name>  ETF  </name>
                        <jib>  1234567891012  </jib>
                        <email>  fakture@etf.com  </email>
                    </client>
                    <date>  2026-06-21  </date>
                    <currency>  BAM  </currency>
                    <items>
                        <item>
                            <description>  Service  </description>
                            <quantity>  3.00  </quantity>
                            <unitPrice>  10.50  </unitPrice>
                        </item>
                    </items>
                </invoice>
                """));

        assertEquals("INV-TRIM", invoice.getId());
        assertEquals("ETF", invoice.getClient().getName());
        assertEquals("1234567891012", invoice.getClient().getJib());
        assertEquals("fakture@etf.com", invoice.getClient().getEmail());
        assertEquals(LocalDate.of(2026, 6, 21), invoice.getDate());
        assertEquals("BAM", invoice.getCurrency());
        assertEquals("Service", invoice.getItems().get(0).getDescription());
        assertEquals(new BigDecimal("3.00"), invoice.getItems().get(0).getQuantity());
        assertEquals(new BigDecimal("10.50"), invoice.getItems().get(0).getUnitPrice());
    }

    @Test
    void missingItemsProducesEmptyList() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <id>INV-NO-ITEMS</id>
                </invoice>
                """));

        assertTrue(invoice.getItems().isEmpty());
    }

    @Test
    void emptyItemsProducesEmptyList() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <items>
                    </items>
                </invoice>
                """));

        assertTrue(invoice.getItems().isEmpty());
    }

    @Test
    void missingClientProducesNullClient() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <id>INV-NO-CLIENT</id>
                </invoice>
                """));

        assertNull(invoice.getClient());
    }

    @Test
    void missingSimpleFieldsProduceNullValues() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <client>
                        <name></name>
                    </client>
                    <items>
                        <item>
                            <description>   </description>
                        </item>
                    </items>
                </invoice>
                """));

        assertNull(invoice.getId());
        assertNull(invoice.getClient().getName());
        assertNull(invoice.getClient().getJib());
        assertNull(invoice.getClient().getEmail());
        assertNull(invoice.getDate());
        assertNull(invoice.getCurrency());
        assertNull(invoice.getItems().get(0).getDescription());
        assertNull(invoice.getItems().get(0).getQuantity());
        assertNull(invoice.getItems().get(0).getUnitPrice());
    }

    @Test
    void negativeQuantityIsParsedRatherThanRejected() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <items>
                        <item>
                            <quantity>-5.25</quantity>
                            <unitPrice>10.00</unitPrice>
                        </item>
                    </items>
                </invoice>
                """));

        assertEquals(new BigDecimal("-5.25"), invoice.getItems().get(0).getQuantity());
    }

    @Test
    void unsupportedCurrencyIsParsedRatherThanRejected() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <currency>RSD</currency>
                </invoice>
                """));

        assertEquals("RSD", invoice.getCurrency());
    }

    @Test
    void malformedXmlIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("<invoice><id>INV-1</invoice>")));

        assertTrue(exception.getMessage().contains("Malformed invoice XML"));
    }

    @Test
    void wrongRootElementIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("<receipt></receipt>")));

        assertEquals("Root element must be invoice", exception.getMessage());
    }

    @Test
    void invalidDateIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("""
                        <invoice>
                            <date>2026-99-99</date>
                        </invoice>
                        """)));

        assertTrue(exception.getMessage().contains("Invalid invoice date: 2026-99-99"));
    }

    @Test
    void invalidQuantityIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("""
                        <invoice>
                            <items>
                                <item>
                                    <quantity>not-a-number</quantity>
                                </item>
                            </items>
                        </invoice>
                        """)));

        assertTrue(exception.getMessage().contains("Invalid quantity in item 1: not-a-number"));
    }

    @Test
    void invalidUnitPriceIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("""
                        <invoice>
                            <items>
                                <item>
                                    <unitPrice>bad</unitPrice>
                                </item>
                            </items>
                        </invoice>
                        """)));

        assertTrue(exception.getMessage().contains("Invalid unit price in item 1: bad"));
    }

    @Test
    void nullByteArrayIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(InvoiceXmlParsingException.class, () -> parser.parse(null));

        assertEquals("Invoice XML must not be null", exception.getMessage());
    }

    @Test
    void emptyByteArrayIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(new byte[0]));

        assertEquals("Invoice XML must not be empty", exception.getMessage());
    }

    @Test
    void doctypeIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("""
                        <!DOCTYPE invoice [
                            <!ELEMENT invoice ANY>
                        ]>
                        <invoice></invoice>
                        """)));

        assertTrue(exception.getMessage().contains("Malformed invoice XML"));
    }

    @Test
    void externalEntityAttemptIsRejected() {
        InvoiceXmlParsingException exception = assertThrows(
                InvoiceXmlParsingException.class,
                () -> parser.parse(bytes("""
                        <!DOCTYPE invoice [
                            <!ENTITY xxe SYSTEM "file:///etc/passwd">
                        ]>
                        <invoice>
                            <id>&xxe;</id>
                        </invoice>
                        """)));

        assertTrue(exception.getMessage().contains("Malformed invoice XML"));
    }

    @Test
    void unknownElementsAreIgnored() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <id>INV-UNKNOWN</id>
                    <ignored>value</ignored>
                    <items>
                        <metadata>ignored</metadata>
                        <item>
                            <description>Known item</description>
                            <unknown>ignored</unknown>
                            <quantity>1</quantity>
                            <unitPrice>2.00</unitPrice>
                        </item>
                    </items>
                </invoice>
                """));

        assertEquals("INV-UNKNOWN", invoice.getId());
        assertEquals(1, invoice.getItems().size());
        assertEquals("Known item", invoice.getItems().get(0).getDescription());
    }

    @Test
    void nestedDuplicateNamesDoNotConfuseDirectChildLookup() throws Exception {
        Invoice invoice = parser.parse(bytes("""
                <invoice>
                    <client>
                        <metadata>
                            <name>Wrong Name</name>
                        </metadata>
                        <name>Correct Name</name>
                        <jib>1234567891012</jib>
                        <email>fakture@etf.com</email>
                    </client>
                    <items>
                        <item>
                            <details>
                                <description>Wrong Description</description>
                                <quantity>999</quantity>
                                <unitPrice>999</unitPrice>
                            </details>
                            <description>Correct Description</description>
                            <quantity>2</quantity>
                            <unitPrice>3.00</unitPrice>
                        </item>
                    </items>
                </invoice>
                """));

        assertEquals("Correct Name", invoice.getClient().getName());
        assertEquals("Correct Description", invoice.getItems().get(0).getDescription());
        assertEquals(new BigDecimal("2"), invoice.getItems().get(0).getQuantity());
        assertEquals(new BigDecimal("3.00"), invoice.getItems().get(0).getUnitPrice());
    }

    private static byte[] resourceBytes(String path) throws IOException {
        try (var input = InvoiceXmlParserTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("Missing test resource: " + path);
            }
            return input.readAllBytes();
        }
    }

    private static byte[] bytes(String xml) {
        return xml.getBytes(StandardCharsets.UTF_8);
    }
}
