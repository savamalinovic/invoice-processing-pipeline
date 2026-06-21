package org.unibl.etf.invoice.common.model;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class Invoice implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private Client client;
    private LocalDate date;
    private String currency;
    private List<InvoiceItem> items = new ArrayList<>();
    private BigDecimal totalBam;
    private RateSource rateSource;

    public Invoice() {
    }

    public Invoice(
            String id,
            Client client,
            LocalDate date,
            String currency,
            List<InvoiceItem> items,
            BigDecimal totalBam,
            RateSource rateSource) {
        this.id = id;
        this.client = client;
        this.date = date;
        this.currency = currency;
        setItems(items);
        this.totalBam = totalBam;
        this.rateSource = rateSource;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Client getClient() {
        return client;
    }

    public void setClient(Client client) {
        this.client = client;
    }

    public LocalDate getDate() {
        return date;
    }

    public void setDate(LocalDate date) {
        this.date = date;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public List<InvoiceItem> getItems() {
        return Collections.unmodifiableList(items);
    }

    public void setItems(List<InvoiceItem> items) {
        this.items = items == null ? new ArrayList<>() : new ArrayList<>(items);
    }

    public BigDecimal getTotalBam() {
        return totalBam;
    }

    public void setTotalBam(BigDecimal totalBam) {
        this.totalBam = totalBam;
    }

    public RateSource getRateSource() {
        return rateSource;
    }

    public void setRateSource(RateSource rateSource) {
        this.rateSource = rateSource;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Invoice invoice)) {
            return false;
        }
        return Objects.equals(id, invoice.id)
                && Objects.equals(client, invoice.client)
                && Objects.equals(date, invoice.date)
                && Objects.equals(currency, invoice.currency)
                && Objects.equals(items, invoice.items)
                && Objects.equals(totalBam, invoice.totalBam)
                && rateSource == invoice.rateSource;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, client, date, currency, items, totalBam, rateSource);
    }

    @Override
    public String toString() {
        return "Invoice{"
                + "id='" + id + '\''
                + ", client=" + client
                + ", date=" + date
                + ", currency='" + currency + '\''
                + ", items=" + items
                + ", totalBam=" + totalBam
                + ", rateSource=" + rateSource
                + '}';
    }
}
