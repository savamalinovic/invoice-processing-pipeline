package org.unibl.etf.invoice.enrichment.rate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.model.RateSource;

class ExchangeRateQuoteTest {
    @Test
    void currencyIsStoredUppercase() {
        ExchangeRateQuote quote = new ExchangeRateQuote(" eur ", BigDecimal.ONE, RateSource.API);

        assertEquals("EUR", quote.getCurrency());
    }

    @Test
    void invalidValuesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ExchangeRateQuote(null, BigDecimal.ONE, RateSource.API));
        assertThrows(IllegalArgumentException.class, () -> new ExchangeRateQuote("EU1", BigDecimal.ONE, RateSource.API));
        assertThrows(IllegalArgumentException.class, () -> new ExchangeRateQuote("EUR", null, RateSource.API));
        assertThrows(IllegalArgumentException.class,
                () -> new ExchangeRateQuote("EUR", BigDecimal.ZERO, RateSource.API));
        assertThrows(NullPointerException.class, () -> new ExchangeRateQuote("EUR", BigDecimal.ONE, null));
    }

    @Test
    void equalsAndHashCodeUseAllFields() {
        ExchangeRateQuote first = new ExchangeRateQuote("EUR", new BigDecimal("1.95583"), RateSource.API);
        ExchangeRateQuote second = new ExchangeRateQuote("EUR", new BigDecimal("1.95583"), RateSource.API);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void textualOutputIsSafe() {
        ExchangeRateQuote quote = new ExchangeRateQuote("EUR", new BigDecimal("1.95583"), RateSource.CACHE);

        String text = quote.toString();

        assertTrue(text.contains("EUR"));
        assertTrue(text.contains("CACHE"));
        assertFalse(text.contains("password"));
    }
}
