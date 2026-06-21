package org.unibl.etf.invoice.parser.xml;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

public class InvoiceXmlParser {
    private static final String DISALLOW_DOCTYPE_DECL = "http://apache.org/xml/features/disallow-doctype-decl";
    private static final String EXTERNAL_GENERAL_ENTITIES = "http://xml.org/sax/features/external-general-entities";
    private static final String EXTERNAL_PARAMETER_ENTITIES = "http://xml.org/sax/features/external-parameter-entities";
    private static final String LOAD_EXTERNAL_DTD = "http://apache.org/xml/features/nonvalidating/load-external-dtd";

    public Invoice parse(byte[] xmlBytes) throws InvoiceXmlParsingException {
        if (xmlBytes == null) {
            throw new InvoiceXmlParsingException("Invoice XML must not be null");
        }
        if (xmlBytes.length == 0) {
            throw new InvoiceXmlParsingException("Invoice XML must not be empty");
        }

        Document document = parseDocument(xmlBytes);
        Element root = document.getDocumentElement();
        if (root == null || !"invoice".equals(root.getTagName())) {
            throw new InvoiceXmlParsingException("Root element must be invoice");
        }

        return new Invoice(
                textOfDirectChild(root, "id"),
                parseClient(directChild(root, "client")),
                parseDate(textOfDirectChild(root, "date")),
                textOfDirectChild(root, "currency"),
                parseItems(directChild(root, "items")),
                null,
                null);
    }

    private static Document parseDocument(byte[] xmlBytes) throws InvoiceXmlParsingException {
        try {
            DocumentBuilder builder = secureDocumentBuilderFactory().newDocumentBuilder();
            builder.setErrorHandler(throwingErrorHandler());
            return builder.parse(new ByteArrayInputStream(xmlBytes));
        } catch (ParserConfigurationException e) {
            throw new InvoiceXmlParsingException("Could not configure secure XML parser", e);
        } catch (SAXException e) {
            throw new InvoiceXmlParsingException("Malformed invoice XML", e);
        } catch (Exception e) {
            throw new InvoiceXmlParsingException("Could not parse invoice XML", e);
        }
    }

    private static DocumentBuilderFactory secureDocumentBuilderFactory() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        setFeature(factory, XMLConstants.FEATURE_SECURE_PROCESSING, true);
        setFeature(factory, DISALLOW_DOCTYPE_DECL, true);
        setFeature(factory, EXTERNAL_GENERAL_ENTITIES, false);
        setFeature(factory, EXTERNAL_PARAMETER_ENTITIES, false);
        setFeature(factory, LOAD_EXTERNAL_DTD, false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        setAttribute(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
        setAttribute(factory, XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory;
    }

    private static void setFeature(DocumentBuilderFactory factory, String feature, boolean value)
            throws ParserConfigurationException {
        try {
            factory.setFeature(feature, value);
        } catch (ParserConfigurationException e) {
            throw new ParserConfigurationException("Required XML security feature is not supported: " + feature);
        }
    }

    private static void setAttribute(DocumentBuilderFactory factory, String attribute, String value)
            throws ParserConfigurationException {
        try {
            factory.setAttribute(attribute, value);
        } catch (IllegalArgumentException e) {
            throw new ParserConfigurationException("Required XML security attribute is not supported: " + attribute);
        }
    }

    private static ErrorHandler throwingErrorHandler() {
        return new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) throws SAXException {
                throw exception;
            }

            @Override
            public void error(SAXParseException exception) throws SAXException {
                throw exception;
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
                throw exception;
            }
        };
    }

    private static Client parseClient(Element clientElement) {
        if (clientElement == null) {
            return null;
        }
        return new Client(
                textOfDirectChild(clientElement, "name"),
                textOfDirectChild(clientElement, "jib"),
                textOfDirectChild(clientElement, "email"));
    }

    private static LocalDate parseDate(String dateText) throws InvoiceXmlParsingException {
        if (dateText == null) {
            return null;
        }
        try {
            return LocalDate.parse(dateText);
        } catch (DateTimeParseException e) {
            throw new InvoiceXmlParsingException("Invalid invoice date: " + dateText, e);
        }
    }

    private static List<InvoiceItem> parseItems(Element itemsElement) throws InvoiceXmlParsingException {
        List<InvoiceItem> items = new ArrayList<>();
        if (itemsElement == null) {
            return items;
        }

        NodeList children = itemsElement.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE && "item".equals(child.getNodeName())) {
                items.add(parseItem((Element) child, items.size() + 1));
            }
        }

        return items;
    }

    private static InvoiceItem parseItem(Element itemElement, int position) throws InvoiceXmlParsingException {
        return new InvoiceItem(
                textOfDirectChild(itemElement, "description"),
                parseDecimal(textOfDirectChild(itemElement, "quantity"), "Invalid quantity in item " + position + ": "),
                parseDecimal(textOfDirectChild(itemElement, "unitPrice"), "Invalid unit price in item " + position + ": "));
    }

    private static BigDecimal parseDecimal(String value, String errorPrefix) throws InvoiceXmlParsingException {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            throw new InvoiceXmlParsingException(errorPrefix + value, e);
        }
    }

    private static Element directChild(Element parent, String childName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE && childName.equals(child.getNodeName())) {
                return (Element) child;
            }
        }
        return null;
    }

    private static String textOfDirectChild(Element parent, String childName) {
        Element child = directChild(parent, childName);
        if (child == null) {
            return null;
        }
        String value = child.getTextContent();
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
