package org.unibl.etf.invoice.enrichment.rate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

public interface ExchangeRateCache extends AutoCloseable {
    Optional<BigDecimal> getRateToBam(String currency, LocalDate date) throws ExchangeRateCacheException;

    void putRateToBam(String currency, LocalDate date, BigDecimal rateToBam) throws ExchangeRateCacheException;

    void remove(String currency, LocalDate date) throws ExchangeRateCacheException;

    @Override
    void close();
}
