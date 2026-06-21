package org.unibl.etf.invoice.common.model;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

public class InvoiceItem implements Serializable {
    private static final long serialVersionUID = 1L;

    private String description;
    private BigDecimal quantity;
    private BigDecimal unitPrice;

    public InvoiceItem() {
    }

    public InvoiceItem(String description, BigDecimal quantity, BigDecimal unitPrice) {
        this.description = description;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public void setQuantity(BigDecimal quantity) {
        this.quantity = quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public void setUnitPrice(BigDecimal unitPrice) {
        this.unitPrice = unitPrice;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof InvoiceItem that)) {
            return false;
        }
        return Objects.equals(description, that.description)
                && Objects.equals(quantity, that.quantity)
                && Objects.equals(unitPrice, that.unitPrice);
    }

    @Override
    public int hashCode() {
        return Objects.hash(description, quantity, unitPrice);
    }

    @Override
    public String toString() {
        return "InvoiceItem{"
                + "description='" + description + '\''
                + ", quantity=" + quantity
                + ", unitPrice=" + unitPrice
                + '}';
    }
}
