package org.unibl.etf.invoice.enrichment.rate;

public class ExchangeRateCacheException extends Exception {
    public ExchangeRateCacheException(String message) {
        super(message);
    }

    public ExchangeRateCacheException(String message, Throwable cause) {
        super(message, cause);
    }
}
