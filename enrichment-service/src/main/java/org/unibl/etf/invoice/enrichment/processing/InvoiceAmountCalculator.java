package org.unibl.etf.invoice.enrichment.processing;

import java.math.BigDecimal;
import java.util.List;

import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;

public class InvoiceAmountCalculator {
    public BigDecimal calculateOriginalTotal(Invoice invoice) throws InvoiceEnrichmentException {
        if (invoice == null) {
            throw new InvoiceEnrichmentException("Invoice must not be null");
        }
        List<InvoiceItem> items = invoice.getItems();
        if (items == null || items.isEmpty()) {
            throw new InvoiceEnrichmentException("Invoice must contain at least one item");
        }

        BigDecimal total = BigDecimal.ZERO;
        for (InvoiceItem item : items) {
            if (item == null) {
                throw new InvoiceEnrichmentException("Invoice item must not be null");
            }
            BigDecimal quantity = requirePositive(item.getQuantity(), "Invoice item quantity");
            BigDecimal unitPrice = requirePositive(item.getUnitPrice(), "Invoice item unit price");
            total = total.add(quantity.multiply(unitPrice));
        }

        if (total.signum() <= 0) {
            throw new InvoiceEnrichmentException("Invoice original total must be greater than zero");
        }
        return total;
    }

    private static BigDecimal requirePositive(BigDecimal value, String name) throws InvoiceEnrichmentException {
        if (value == null) {
            throw new InvoiceEnrichmentException(name + " must not be null");
        }
        if (value.signum() <= 0) {
            throw new InvoiceEnrichmentException(name + " must be greater than zero");
        }
        return value;
    }
}
