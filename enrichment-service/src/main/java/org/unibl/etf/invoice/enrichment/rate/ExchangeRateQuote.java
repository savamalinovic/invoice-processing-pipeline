package org.unibl.etf.invoice.enrichment.rate;

import java.math.BigDecimal;
import java.util.Objects;

import org.unibl.etf.invoice.common.model.RateSource;

public final class ExchangeRateQuote {
    private final String currency;
    private final BigDecimal rateToBam;
    private final RateSource rateSource;

    public ExchangeRateQuote(String currency, BigDecimal rateToBam, RateSource rateSource) {
        this.currency = ExchangeRateCurrency.normalize(currency);
        this.rateToBam = requirePositive(rateToBam, "rateToBam");
        this.rateSource = Objects.requireNonNull(rateSource, "rateSource must not be null");
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getRateToBam() {
        return rateToBam;
    }

    public RateSource getRateSource() {
        return rateSource;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ExchangeRateQuote that)) {
            return false;
        }
        return Objects.equals(currency, that.currency)
                && Objects.equals(rateToBam, that.rateToBam)
                && rateSource == that.rateSource;
    }

    @Override
    public int hashCode() {
        return Objects.hash(currency, rateToBam, rateSource);
    }

    @Override
    public String toString() {
        return "ExchangeRateQuote{"
                + "currency='" + currency + '\''
                + ", rateToBam=" + rateToBam
                + ", rateSource=" + rateSource
                + '}';
    }

    private static BigDecimal requirePositive(BigDecimal value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }
}
