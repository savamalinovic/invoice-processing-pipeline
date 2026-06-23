package org.unibl.etf.invoice.enrichment.rate;

public interface ExchangeRateProvider {
    ExchangeRateQuote getRateToBam(String currency) throws ExchangeRateException;
}
