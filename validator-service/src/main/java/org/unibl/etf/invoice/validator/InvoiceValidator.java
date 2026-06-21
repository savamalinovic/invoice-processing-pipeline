package org.unibl.etf.invoice.validator;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.ValidationResult;

public class InvoiceValidator {
    private static final Pattern JIB_PATTERN = Pattern.compile("\\d{13}");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Set<String> SUPPORTED_CURRENCIES = Set.of("BAM", "EUR", "USD", "CHF", "GBP");
    private static final BigDecimal MAX_TOTAL = new BigDecimal("1000000");

    private final Clock clock;

    public InvoiceValidator() {
        this(Clock.systemUTC());
    }

    public InvoiceValidator(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ValidationResult validate(Invoice invoice) {
        List<String> errors = new ArrayList<>();

        if (invoice == null) {
            errors.add("Invoice must not be null");
            return buildResult(errors);
        }

        validateClient(invoice.getClient(), errors);
        validateDate(invoice.getDate(), errors);
        BigDecimal total = validateItemsAndCalculateTotal(invoice.getItems(), errors);
        validateCurrency(invoice.getCurrency(), errors);
        validateTotal(total, errors);

        return buildResult(errors);
    }

    private void validateClient(Client client, List<String> errors) {
        if (client == null) {
            errors.add("Client must not be null");
            return;
        }

        if (!JIB_PATTERN.matcher(String.valueOf(client.getJib())).matches()) {
            errors.add("Client JIB must contain exactly 13 digits");
        }

        String email = client.getEmail();
        if (email == null || email.isBlank()) {
            errors.add("Client email must not be blank");
        } else if (!EMAIL_PATTERN.matcher(email).matches()) {
            errors.add("Client email must be valid");
        }
    }

    private void validateDate(LocalDate date, List<String> errors) {
        if (date == null) {
            errors.add("Invoice date must not be null");
            return;
        }

        LocalDate today = LocalDate.now(clock);
        if (date.isAfter(today)) {
            errors.add("Invoice date must not be in the future");
        }
        if (date.isBefore(today.minusDays(365))) {
            errors.add("Invoice date must not be older than 365 days");
        }
    }

    private BigDecimal validateItemsAndCalculateTotal(List<InvoiceItem> items, List<String> errors) {
        BigDecimal total = BigDecimal.ZERO;

        if (items == null || items.isEmpty()) {
            errors.add("Invoice must contain at least one item");
            return total;
        }

        for (int i = 0; i < items.size(); i++) {
            InvoiceItem item = items.get(i);
            int position = i + 1;

            if (item == null) {
                errors.add("Item " + position + " must not be null");
                continue;
            }

            BigDecimal quantity = item.getQuantity();
            BigDecimal unitPrice = item.getUnitPrice();

            if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
                errors.add("Item " + position + " quantity must be positive");
            }
            if (unitPrice == null || unitPrice.compareTo(BigDecimal.ZERO) <= 0) {
                errors.add("Item " + position + " unit price must be positive");
            }
            if (quantity != null && unitPrice != null) {
                total = total.add(quantity.multiply(unitPrice));
            }
        }

        return total;
    }

    private void validateCurrency(String currency, List<String> errors) {
        if (!SUPPORTED_CURRENCIES.contains(currency)) {
            errors.add("Currency must be one of BAM, EUR, USD, CHF, GBP");
        }
    }

    private void validateTotal(BigDecimal total, List<String> errors) {
        if (total.compareTo(BigDecimal.ZERO) <= 0) {
            errors.add("Invoice total must be greater than zero");
        }
        if (total.compareTo(MAX_TOTAL) >= 0) {
            errors.add("Invoice total must be less than 1000000");
        }
    }

    private ValidationResult buildResult(List<String> errors) {
        return new ValidationResult(errors.isEmpty(), errors, Instant.now(clock).toString());
    }
}
