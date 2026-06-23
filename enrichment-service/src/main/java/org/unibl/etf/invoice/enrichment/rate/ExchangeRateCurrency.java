package org.unibl.etf.invoice.enrichment.rate;

import java.util.Locale;

final class ExchangeRateCurrency {
    private ExchangeRateCurrency() {
    }

    static String normalize(String currency) {
        if (currency == null) {
            throw new IllegalArgumentException("currency must not be null");
        }

        String normalized = currency.trim().toUpperCase(Locale.ROOT);
        if (normalized.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        if (normalized.length() != 3) {
            throw new IllegalArgumentException("currency must contain exactly three ASCII letters");
        }
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if (ch < 'A' || ch > 'Z') {
                throw new IllegalArgumentException("currency must contain exactly three ASCII letters");
            }
        }

        return normalized;
    }
}
