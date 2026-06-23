package org.unibl.etf.invoice.enrichment.rate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.unibl.etf.invoice.enrichment.config.EnrichmentConfig;

public class OpenExchangeRateApiClient implements ExchangeRateApi {
    private static final Logger LOGGER = LoggerFactory.getLogger(OpenExchangeRateApiClient.class);
    private static final String BAM = "BAM";
    private static final String SUCCESS = "success";

    private final URI apiUri;
    private final Duration requestTimeout;
    private final int calculationScale;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public OpenExchangeRateApiClient(EnrichmentConfig config) {
        this(
                config.getExchangeRateApiUrl(),
                config.getExchangeRateApiConnectTimeoutMs(),
                config.getExchangeRateApiRequestTimeoutMs(),
                config.getExchangeRateCalculationScale());
    }

    OpenExchangeRateApiClient(
            URI apiUri,
            int connectTimeoutMs,
            int requestTimeoutMs,
            int calculationScale) {
        this(
                apiUri,
                requestTimeoutMs,
                calculationScale,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(requirePositive(connectTimeoutMs, "connectTimeoutMs")))
                        .build(),
                new ObjectMapper());
    }

    OpenExchangeRateApiClient(
            URI apiUri,
            int requestTimeoutMs,
            int calculationScale,
            HttpClient httpClient,
            ObjectMapper objectMapper) {
        this.apiUri = Objects.requireNonNull(apiUri, "apiUri must not be null");
        this.requestTimeout = Duration.ofMillis(requirePositive(requestTimeoutMs, "requestTimeoutMs"));
        this.calculationScale = requireScale(calculationScale);
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public BigDecimal fetchRateToBam(String currency) throws ExchangeRateException {
        String normalizedCurrency = normalizeCurrency(currency);
        HttpRequest request = HttpRequest.newBuilder(apiUri)
                .timeout(requestTimeout)
                .header("Accept", "application/json")
                .GET()
                .build();

        LOGGER.debug("Exchange-rate API request beginning currency={}", normalizedCurrency);
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExchangeRateException(
                    "Exchange-rate API request interrupted currency=" + normalizedCurrency,
                    e);
        } catch (IOException e) {
            throw new ExchangeRateException(
                    "Exchange-rate API request failed currency=" + normalizedCurrency,
                    e);
        }

        int status = response.statusCode();
        if (status != 200) {
            if (status == 429) {
                LOGGER.warn("Exchange-rate API rate limited status={} currency={}", status, normalizedCurrency);
            } else if (status >= 500) {
                LOGGER.warn("Exchange-rate API server failure status={} currency={}", status, normalizedCurrency);
            } else {
                LOGGER.warn("Exchange-rate API unsuccessful HTTP response status={} currency={}",
                        status,
                        normalizedCurrency);
            }
            throw new ExchangeRateException(
                    "Exchange-rate API returned status=" + status + " currency=" + normalizedCurrency);
        }

        JsonNode root = parseBody(response.body(), normalizedCurrency);
        validateResponseMetadata(root, normalizedCurrency);
        BigDecimal apiRate = readApiRate(root, normalizedCurrency);
        BigDecimal rateToBam = BigDecimal.ONE.divide(apiRate, calculationScale, RoundingMode.HALF_UP);
        LOGGER.info("External API rate successfully obtained currency={}", normalizedCurrency);
        return rateToBam;
    }

    static String normalizeCurrency(String currency) throws ExchangeRateException {
        try {
            return ExchangeRateCurrency.normalize(currency);
        } catch (IllegalArgumentException e) {
            throw new ExchangeRateException("Invalid currency", e);
        }
    }

    private JsonNode parseBody(String body, String currency) throws ExchangeRateException {
        try {
            return objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new ExchangeRateException("Exchange-rate API returned malformed JSON currency=" + currency, e);
        }
    }

    private static void validateResponseMetadata(JsonNode root, String currency) throws ExchangeRateException {
        if (root == null || !root.isObject()) {
            LOGGER.warn("Exchange-rate API response is not a JSON object currency={}", currency);
            throw new ExchangeRateException("Exchange-rate API response is not a JSON object currency=" + currency);
        }
        if (!SUCCESS.equals(root.path("result").asText(null))) {
            LOGGER.warn("Exchange-rate API unsuccessful result currency={}", currency);
            throw new ExchangeRateException("Exchange-rate API result was not success currency=" + currency);
        }
        if (!BAM.equals(root.path("base_code").asText(null))) {
            LOGGER.warn("Exchange-rate API wrong base code currency={}", currency);
            throw new ExchangeRateException("Exchange-rate API base code was not BAM currency=" + currency);
        }
        if (!root.path("rates").isObject()) {
            LOGGER.warn("Exchange-rate API rates object missing currency={}", currency);
            throw new ExchangeRateException("Exchange-rate API rates object missing currency=" + currency);
        }
    }

    private static BigDecimal readApiRate(JsonNode root, String currency) throws ExchangeRateException {
        JsonNode rateNode = root.path("rates").get(currency);
        if (rateNode == null || !rateNode.isNumber()) {
            LOGGER.warn("Exchange-rate API rate unavailable currency={}", currency);
            throw new ExchangeRateException("Exchange-rate API rate missing currency=" + currency);
        }

        BigDecimal apiRate = rateNode.decimalValue();
        if (apiRate.signum() <= 0) {
            LOGGER.warn("Exchange-rate API invalid rate currency={}", currency);
            throw new ExchangeRateException("Exchange-rate API rate must be greater than zero currency=" + currency);
        }

        return apiRate;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }

    private static int requireScale(int value) {
        if (value < 6 || value > 18) {
            throw new IllegalArgumentException("calculationScale must be between 6 and 18");
        }
        return value;
    }
}
