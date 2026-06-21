package org.unibl.etf.invoice.validator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.common.model.ValidationResult;

class InvoiceValidatorTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-21T10:15:30Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 6, 21);

    private final InvoiceValidator validator = new InvoiceValidator(FIXED_CLOCK);

    @Test
    void validatesCompletelyValidBamInvoice() {
        ValidationResult result = validator.validate(validInvoice());

        assertValid(result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BAM", "EUR", "USD", "CHF", "GBP"})
    void acceptsEverySupportedCurrency(String currency) {
        Invoice invoice = validInvoice();
        invoice.setCurrency(currency);

        ValidationResult result = validator.validate(invoice);

        assertValid(result);
    }

    @Test
    void rejectsInvalidJibLength() {
        Invoice invoice = validInvoice();
        invoice.getClient().setJib("123456789012");

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Client JIB must contain exactly 13 digits");
    }

    @Test
    void rejectsJibContainingLetters() {
        Invoice invoice = validInvoice();
        invoice.getClient().setJib("123456789012A");

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Client JIB must contain exactly 13 digits");
    }

    @Test
    void rejectsFutureDate() {
        Invoice invoice = validInvoice();
        invoice.setDate(TODAY.plusDays(1));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Invoice date must not be in the future");
    }

    @Test
    void acceptsDateExactly365DaysOld() {
        Invoice invoice = validInvoice();
        invoice.setDate(TODAY.minusDays(365));

        ValidationResult result = validator.validate(invoice);

        assertValid(result);
    }

    @Test
    void rejectsDate366DaysOld() {
        Invoice invoice = validInvoice();
        invoice.setDate(TODAY.minusDays(366));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Invoice date must not be older than 365 days");
    }

    @Test
    void rejectsEmptyItemList() {
        Invoice invoice = validInvoice();
        invoice.setItems(List.of());

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Invoice must contain at least one item");
        assertInvalidWithError(result, "Invoice total must be greater than zero");
    }

    @Test
    void rejectsNullItem() {
        Invoice invoice = validInvoice();
        List<InvoiceItem> items = new ArrayList<>();
        items.add(null);
        invoice.setItems(items);

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Item 1 must not be null");
    }

    @Test
    void rejectsZeroQuantity() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("0"), new BigDecimal("10.00"));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Item 1 quantity must be positive");
    }

    @Test
    void rejectsNegativeQuantity() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("-1.00"), new BigDecimal("10.00"));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Item 1 quantity must be positive");
    }

    @Test
    void rejectsZeroUnitPrice() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("2.00"), new BigDecimal("0"));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Item 1 unit price must be positive");
    }

    @Test
    void rejectsNegativeUnitPrice() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("2.00"), new BigDecimal("-10.00"));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Item 1 unit price must be positive");
    }

    @Test
    void rejectsUnsupportedCurrency() {
        Invoice invoice = validInvoice();
        invoice.setCurrency("RSD");

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Currency must be one of BAM, EUR, USD, CHF, GBP");
    }

    @Test
    void rejectsLowercaseCurrency() {
        Invoice invoice = validInvoice();
        invoice.setCurrency("bam");

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Currency must be one of BAM, EUR, USD, CHF, GBP");
    }

    @Test
    void rejectsInvalidEmail() {
        Invoice invoice = validInvoice();
        invoice.getClient().setEmail("client@example");

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Client email must be valid");
    }

    @Test
    void rejectsNullClient() {
        Invoice invoice = validInvoice();
        invoice.setClient(null);

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Client must not be null");
    }

    @Test
    void acceptsTotalGreaterThanZero() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("1.00"), new BigDecimal("0.01"));

        ValidationResult result = validator.validate(invoice);

        assertValid(result);
    }

    @Test
    void acceptsTotalJustBelowOneMillion() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("1"), new BigDecimal("999999.99"));

        ValidationResult result = validator.validate(invoice);

        assertValid(result);
    }

    @Test
    void rejectsTotalExactlyOneMillion() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("1"), new BigDecimal("1000000"));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Invoice total must be less than 1000000");
    }

    @Test
    void rejectsTotalAboveOneMillion() {
        Invoice invoice = validInvoiceWithItem(new BigDecimal("1"), new BigDecimal("1000000.01"));

        ValidationResult result = validator.validate(invoice);

        assertInvalidWithError(result, "Invoice total must be less than 1000000");
    }

    @Test
    void collectsMultipleInvalidFieldErrors() {
        Invoice invoice = validInvoice();
        invoice.getClient().setJib("invalid");
        invoice.getClient().setEmail("bad-email");
        invoice.setDate(TODAY.plusDays(2));
        invoice.setCurrency("bam");
        invoice.setItems(List.of(new InvoiceItem("Invalid", BigDecimal.ZERO, new BigDecimal("-1"))));

        ValidationResult result = validator.validate(invoice);

        assertFalse(result.isValid());
        assertTrue(result.getErrors().contains("Client JIB must contain exactly 13 digits"));
        assertTrue(result.getErrors().contains("Client email must be valid"));
        assertTrue(result.getErrors().contains("Invoice date must not be in the future"));
        assertTrue(result.getErrors().contains("Item 1 quantity must be positive"));
        assertTrue(result.getErrors().contains("Item 1 unit price must be positive"));
        assertTrue(result.getErrors().contains("Currency must be one of BAM, EUR, USD, CHF, GBP"));
        assertTrue(result.getErrors().contains("Invoice total must be greater than zero"));
    }

    @Test
    void handlesNullInvoiceSafely() {
        ValidationResult result = validator.validate(null);

        assertFalse(result.isValid());
        assertEquals(List.of("Invoice must not be null"), result.getErrors());
    }

    @Test
    void usesTimestampFromSuppliedClock() {
        ValidationResult result = validator.validate(validInvoice());

        assertEquals("2026-06-21T10:15:30Z", result.getValidatorTimestamp());
    }

    @Test
    void validationDoesNotChangeTotalBamOrOtherInputData() {
        Invoice invoice = validInvoice();
        Invoice beforeValidation = copyOf(invoice);

        ValidationResult result = validator.validate(invoice);

        assertValid(result);
        assertEquals(new BigDecimal("321.45"), invoice.getTotalBam());
        assertEquals(beforeValidation, invoice);
    }

    private static Invoice validInvoice() {
        return validInvoiceWithItem(new BigDecimal("2.00"), new BigDecimal("50.00"));
    }

    private static Invoice validInvoiceWithItem(BigDecimal quantity, BigDecimal unitPrice) {
        return new Invoice(
                "INV-001",
                new Client("Example Client", "1234567890123", "client@example.com"),
                TODAY,
                "BAM",
                List.of(new InvoiceItem("Software license", quantity, unitPrice)),
                new BigDecimal("321.45"),
                RateSource.API);
    }

    private static Invoice copyOf(Invoice invoice) {
        Client client = invoice.getClient();
        Client clientCopy = new Client(client.getName(), client.getJib(), client.getEmail());
        List<InvoiceItem> itemCopies = invoice.getItems().stream()
                .map(item -> new InvoiceItem(item.getDescription(), item.getQuantity(), item.getUnitPrice()))
                .toList();

        return new Invoice(
                invoice.getId(),
                clientCopy,
                invoice.getDate(),
                invoice.getCurrency(),
                itemCopies,
                invoice.getTotalBam(),
                invoice.getRateSource());
    }

    private static void assertValid(ValidationResult result) {
        assertTrue(result.isValid());
        assertTrue(result.getErrors().isEmpty());
        assertEquals("2026-06-21T10:15:30Z", result.getValidatorTimestamp());
    }

    private static void assertInvalidWithError(ValidationResult result, String expectedError) {
        assertFalse(result.isValid());
        assertTrue(result.getErrors().contains(expectedError), () -> "Expected error: " + expectedError
                + ", actual errors: " + result.getErrors());
        assertEquals("2026-06-21T10:15:30Z", result.getValidatorTimestamp());
    }
}
