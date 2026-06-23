package org.unibl.etf.invoice.enrichment.rate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OpenExchangeRateApiClientTest {
    private static final int SCALE = 12;

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void successfulEurResponseReturnsInvertedRateToBam() throws Exception {
        startServer(200, successBody("\"EUR\":0.5"), 0);

        BigDecimal rate = client().fetchRateToBam("EUR");

        assertEquals(new BigDecimal("2.000000000000"), rate);
    }

    @Test
    void bamResponseReturnsOne() throws Exception {
        startServer(200, successBody("\"BAM\":1"), 0);

        BigDecimal rate = client().fetchRateToBam("BAM");

        assertEquals(0, BigDecimal.ONE.compareTo(rate));
    }

    @Test
    void exactBigDecimalBehaviorIsPreserved() throws Exception {
        startServer(200, successBody("\"USD\":2.5"), 0);

        BigDecimal rate = client().fetchRateToBam("USD");

        assertEquals(new BigDecimal("0.400000000000"), rate);
    }

    @Test
    void lowercaseInputIsNormalized() throws Exception {
        startServer(200, successBody("\"EUR\":0.5"), 0);

        BigDecimal rate = client().fetchRateToBam("eur");

        assertEquals(new BigDecimal("2.000000000000"), rate);
    }

    @Test
    void surroundingWhitespaceIsNormalized() throws Exception {
        startServer(200, successBody("\"EUR\":0.5"), 0);

        BigDecimal rate = client().fetchRateToBam("  eur  ");

        assertEquals(new BigDecimal("2.000000000000"), rate);
    }

    @Test
    void nullCurrencyIsRejected() {
        assertThrows(ExchangeRateException.class, () -> clientWithoutServer().fetchRateToBam(null));
    }

    @Test
    void blankCurrencyIsRejected() {
        assertThrows(ExchangeRateException.class, () -> clientWithoutServer().fetchRateToBam("   "));
    }

    @Test
    void malformedCurrencyIsRejected() {
        assertThrows(ExchangeRateException.class, () -> clientWithoutServer().fetchRateToBam("EU1"));
        assertThrows(ExchangeRateException.class, () -> clientWithoutServer().fetchRateToBam("EURO"));
    }

    @Test
    void http429ThrowsExchangeRateException() throws Exception {
        startServer(429, "{\"result\":\"error\"}", 0);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> client().fetchRateToBam("EUR"));

        assertTrue(exception.getMessage().contains("status=429"));
        assertTrue(exception.getMessage().contains("currency=EUR"));
    }

    @Test
    void http500ThrowsExchangeRateException() throws Exception {
        startServer(500, "{\"result\":\"error\"}", 0);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> client().fetchRateToBam("EUR"));

        assertTrue(exception.getMessage().contains("status=500"));
    }

    @Test
    void otherNon200ResponseThrowsExchangeRateException() throws Exception {
        startServer(404, "{\"result\":\"error\"}", 0);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> client().fetchRateToBam("EUR"));

        assertTrue(exception.getMessage().contains("status=404"));
    }

    @Test
    void malformedJsonThrowsExchangeRateException() throws Exception {
        startServer(200, "{not-json", 0);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> client().fetchRateToBam("EUR"));

        assertTrue(exception.getMessage().contains("malformed JSON"));
        assertTrue(exception.getCause() != null);
    }

    @Test
    void errorResultThrowsExchangeRateException() throws Exception {
        startServer(200, """
                {"result":"error","base_code":"BAM","rates":{"EUR":0.5}}
                """, 0);

        assertThrows(ExchangeRateException.class, () -> client().fetchRateToBam("EUR"));
    }

    @Test
    void wrongBaseCodeThrowsExchangeRateException() throws Exception {
        startServer(200, """
                {"result":"success","base_code":"EUR","rates":{"EUR":0.5}}
                """, 0);

        assertThrows(ExchangeRateException.class, () -> client().fetchRateToBam("EUR"));
    }

    @Test
    void missingRatesObjectThrowsExchangeRateException() throws Exception {
        startServer(200, """
                {"result":"success","base_code":"BAM"}
                """, 0);

        assertThrows(ExchangeRateException.class, () -> client().fetchRateToBam("EUR"));
    }

    @Test
    void missingRequestedCurrencyThrowsExchangeRateException() throws Exception {
        startServer(200, successBody("\"USD\":1.8"), 0);

        assertThrows(ExchangeRateException.class, () -> client().fetchRateToBam("EUR"));
    }

    @Test
    void zeroRateThrowsExchangeRateException() throws Exception {
        startServer(200, successBody("\"EUR\":0"), 0);

        assertThrows(ExchangeRateException.class, () -> client().fetchRateToBam("EUR"));
    }

    @Test
    void negativeRateThrowsExchangeRateException() throws Exception {
        startServer(200, successBody("\"EUR\":-0.5"), 0);

        assertThrows(ExchangeRateException.class, () -> client().fetchRateToBam("EUR"));
    }

    @Test
    void requestTimeoutThrowsExchangeRateException() throws Exception {
        startServer(200, successBody("\"EUR\":0.5"), 500);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> new OpenExchangeRateApiClient(serverUri(), 1000, 50, SCALE).fetchRateToBam("EUR"));

        assertTrue(exception.getMessage().contains("currency=EUR"));
        assertTrue(exception.getCause() != null);
    }

    @Test
    void responseBodyIsNotLeakedThroughExceptionMessages() throws Exception {
        String sensitiveBody = "{\"result\":\"error\",\"secret\":\"DO-NOT-LEAK-BODY\"}";
        startServer(500, sensitiveBody, 0);

        ExchangeRateException exception = assertThrows(ExchangeRateException.class,
                () -> client().fetchRateToBam("EUR"));

        assertFalse(exception.getMessage().contains("DO-NOT-LEAK-BODY"));
    }

    @Test
    void repeatedCallsReuseTheSameClientComponent() throws Exception {
        TrackingHttpClient trackingHttpClient = new TrackingHttpClient(successBody("\"EUR\":0.5"));
        OpenExchangeRateApiClient apiClient = new OpenExchangeRateApiClient(
                URI.create("http://localhost/latest/BAM"),
                5000,
                SCALE,
                trackingHttpClient,
                new ObjectMapper());

        assertEquals(new BigDecimal("2.000000000000"), apiClient.fetchRateToBam("EUR"));
        assertEquals(new BigDecimal("2.000000000000"), apiClient.fetchRateToBam("EUR"));

        assertEquals(2, trackingHttpClient.sendCount());
        assertSame(trackingHttpClient, trackingHttpClient.lastClient());
    }

    private OpenExchangeRateApiClient client() {
        return new OpenExchangeRateApiClient(serverUri(), 1000, 1000, SCALE);
    }

    private OpenExchangeRateApiClient clientWithoutServer() {
        return new OpenExchangeRateApiClient(URI.create("http://localhost/latest/BAM"), 1000, 1000, SCALE);
    }

    private URI serverUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v6/latest/BAM");
    }

    private void startServer(int status, String body, long delayMs) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v6/latest/BAM", exchange -> respond(exchange, status, body, delayMs));
        server.start();
    }

    private static void respond(HttpExchange exchange, int status, String body, long delayMs) throws IOException {
        if (delayMs > 0) {
            try {
                TimeUnit.MILLISECONDS.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        try (var responseBody = exchange.getResponseBody()) {
            responseBody.write(response);
        }
    }

    private static String successBody(String ratesBody) {
        return """
                {"result":"success","base_code":"BAM","rates":{%s}}
                """.formatted(ratesBody);
    }

    private static final class TrackingHttpClient extends HttpClient {
        private final String body;
        private final AtomicInteger sendCount = new AtomicInteger();
        private volatile TrackingHttpClient lastClient;

        private TrackingHttpClient(String body) {
            this.body = body;
        }

        private int sendCount() {
            return sendCount.get();
        }

        private TrackingHttpClient lastClient() {
            return lastClient;
        }

        @Override
        public Optional<java.net.CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return Optional.of(Duration.ofSeconds(1));
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            try {
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, null, new SecureRandom());
                return context;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public SSLParameters sslParameters() {
            return new SSLParameters();
        }

        @Override
        public Optional<java.net.Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler)
                throws IOException, InterruptedException {
            lastClient = this;
            sendCount.incrementAndGet();
            HttpResponse.ResponseInfo responseInfo = new HttpResponse.ResponseInfo() {
                @Override
                public int statusCode() {
                    return 200;
                }

                @Override
                public HttpHeaders headers() {
                    return HttpHeaders.of(java.util.Map.of(), (first, second) -> true);
                }

                @Override
                public Version version() {
                    return Version.HTTP_1_1;
                }
            };
            HttpResponse.BodySubscriber<T> subscriber = responseBodyHandler.apply(responseInfo);
            subscriber.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long n) {
                }

                @Override
                public void cancel() {
                }
            });
            subscriber.onNext(java.util.List.of(java.nio.ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8))));
            subscriber.onComplete();
            try {
                T responseBody = subscriber.getBody().toCompletableFuture().get();
                return new SimpleHttpResponse<>(request, responseBody);
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException(e);
            }
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler) {
            try {
                return CompletableFuture.completedFuture(send(request, responseBodyHandler));
            } catch (IOException | InterruptedException e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler,
                HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            return sendAsync(request, responseBodyHandler).exceptionallyCompose(ex ->
                    CompletableFuture.failedFuture(new CompletionException(ex)));
        }
    }

    private record SimpleHttpResponse<T>(HttpRequest request, T body) implements HttpResponse<T> {
        @Override
        public int statusCode() {
            return 200;
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(java.util.Map.of(), (first, second) -> true);
        }

        @Override
        public Optional<HttpResponse<T>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }

        @Override
        public Optional<javax.net.ssl.SSLSession> sslSession() {
            return Optional.empty();
        }
    }
}
