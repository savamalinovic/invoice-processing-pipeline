package org.unibl.etf.invoice.enrichment.rate;

import java.math.BigDecimal;

@FunctionalInterface
public interface ExchangeRateApi {
    BigDecimal fetchRateToBam(String currency) throws ExchangeRateException;
}
