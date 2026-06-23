package org.unibl.etf.invoice.restapi.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.ClientInvoiceSummary;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.restapi.config.RestApiConfig;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepository;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException;
import org.unibl.etf.invoice.restapi.repository.InvoiceQueryRepositoryException.Category;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

class RestApiServerIntegrationTest {
    private final FakeRepository repository = new FakeRepository();
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private RestApiServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        repository.records = List.of(
                record("INV-1", InvoiceStatus.APPROVED, new BigDecimal("10.00")),
                record("INV-2", InvoiceStatus.PENDING_APPROVAL, null));
        repository.summary = Optional.of(new ClientInvoiceSummary(
                "1234567890123",
                new BigDecimal("10.00"),
                1L,
                "INV-1",
                "2026-06-23T10:00:00Z"));
        repository.pendingCount = 1L;

        RestApiConfig config = RestApiConfig.forTesting(testProperties(), name -> null);
        InvoiceQueryService service = new InvoiceQueryService(repository, 2);
        Clock clock = Clock.fixed(Instant.parse("2026-06-23T12:00:00Z"), ZoneOffset.UTC);
        server = new RestApiServer(config, service, clock, 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.actualPort() + "/api";
    }

    @AfterEach
    void closeServer() {
        if (server != null) {
            server.close();
            server.close();
        }
    }

    @Test
    void listReturnsJsonArrayAndSupportsEmptyAndFilteredResults() throws Exception {
        HttpResponse<String> all = get("/invoices");
        assertEquals(200, all.statusCode());
        assertJson(all);
        assertTrue(all.body().startsWith("["));
        assertTrue(all.body().contains("\"invoiceId\":\"INV-1\""));

        HttpResponse<String> filtered = get("/invoices?status=pending");
        assertEquals(200, filtered.statusCode());
        assertTrue(filtered.body().contains("PENDING_APPROVAL"));
        assertFalse(filtered.body().contains("APPROVED"));

        repository.records = List.of();
        HttpResponse<String> empty = get("/invoices");
        assertEquals(200, empty.statusCode());
        assertEquals("[]", empty.body());
    }

    @Test
    void detailMissingAndInvalidStatusReturnJsonErrors() throws Exception {
        HttpResponse<String> detail = get("/invoices/INV-1");
        assertEquals(200, detail.statusCode());
        assertTrue(detail.body().contains("\"invoiceId\":\"INV-1\""));

        HttpResponse<String> missing = get("/invoices/MISSING");
        assertEquals(404, missing.statusCode());
        assertJson(missing);
        assertTrue(missing.body().contains("\"message\":\"Invoice not found\""));

        HttpResponse<String> invalidStatus = get("/invoices?status=retry");
        assertEquals(400, invalidStatus.statusCode());
        assertJson(invalidStatus);
        assertSafeError(invalidStatus.body());
    }

    @Test
    void clientSummaryAndStatsUseExpectedFieldNames() throws Exception {
        HttpResponse<String> summary = get("/clients/1234567890123/summary");
        assertEquals(200, summary.statusCode());
        assertTrue(summary.body().contains("\"jib\":\"1234567890123\""));
        assertTrue(summary.body().contains("\"totalBAM\":10.00"));

        HttpResponse<String> invalidJib = get("/clients/not-a-jib/summary");
        assertEquals(400, invalidJib.statusCode());
        assertJson(invalidJib);

        repository.summary = Optional.empty();
        HttpResponse<String> missingSummary = get("/clients/1234567890123/summary");
        assertEquals(404, missingSummary.statusCode());

        repository.summary = Optional.of(new ClientInvoiceSummary(
                "1234567890123",
                new BigDecimal("10.00"),
                1L,
                "INV-1",
                "2026-06-23T10:00:00Z"));
        HttpResponse<String> stats = get("/stats");
        assertEquals(200, stats.statusCode());
        assertTrue(stats.body().contains("\"totalInvoices\":2"));
        assertTrue(stats.body().contains("\"totalBAM\":10.00"));
        assertTrue(stats.body().contains("\"averageBAM\":10.00"));
        assertTrue(stats.body().contains("\"pendingCount\":1"));
    }

    @Test
    void repositoryAndUnexpectedFailuresReturnSafeJson() throws Exception {
        repository.failure = new InvoiceQueryRepositoryException("redis host secret", Category.UNAVAILABLE);
        HttpResponse<String> unavailable = get("/invoices");
        assertEquals(503, unavailable.statusCode());
        assertSafeError(unavailable.body());
        assertFalse(unavailable.body().contains("redis host secret"));

        repository.failure = new InvoiceQueryRepositoryException("bad json", Category.CORRUPT_DATA);
        HttpResponse<String> corrupt = get("/invoices");
        assertEquals(500, corrupt.statusCode());
        assertSafeError(corrupt.body());

        repository.failure = null;
        repository.runtimeFailure = new IllegalStateException("implementation detail");
        HttpResponse<String> unexpected = get("/invoices");
        assertEquals(500, unexpected.statusCode());
        assertSafeError(unexpected.body());
        assertFalse(unexpected.body().contains("implementation detail"));
    }

    @Test
    void unsupportedMethodUnknownPathConcurrentRequestsAndCloseBehavior() throws Exception {
        HttpRequest post = HttpRequest.newBuilder(URI.create(baseUrl + "/invoices"))
                .timeout(Duration.ofSeconds(2))
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> unsupported = client.send(post, HttpResponse.BodyHandlers.ofString());
        assertEquals(405, unsupported.statusCode());
        assertJson(unsupported);

        HttpResponse<String> unknown = get("/unknown");
        assertEquals(404, unknown.statusCode());
        assertJson(unknown);

        List<CompletableFuture<HttpResponse<String>>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/invoices"))
                    .timeout(Duration.ofSeconds(2))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            futures.add(client.sendAsync(request, HttpResponse.BodyHandlers.ofString()));
        }
        for (CompletableFuture<HttpResponse<String>> future : futures) {
            assertEquals(200, future.get(3, TimeUnit.SECONDS).statusCode());
        }

        server.close();
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/invoices"))
                .timeout(Duration.ofMillis(500))
                .header("Accept", "application/json")
                .GET()
                .build();
        assertTrue(client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).isCompletedExceptionally()
                || failsToSend(request));
    }

    private boolean failsToSend(HttpRequest request) {
        try {
            client.send(request, HttpResponse.BodyHandlers.ofString());
            return false;
        } catch (IOException e) {
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(2))
                .header("Accept", "application/json")
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void assertJson(HttpResponse<String> response) {
        String contentType = response.headers().firstValue("content-type").orElse("");
        if (!contentType.isBlank()) {
            assertTrue(contentType.startsWith("application/json"), "headers=" + response.headers().map());
        }
        String body = response.body().stripLeading();
        assertTrue(body.startsWith("{") || body.startsWith("["), "body=" + response.body());
    }

    private static void assertSafeError(String body) {
        assertTrue(body.contains("\"timestamp\":\"2026-06-23T12:00:00Z\""));
        assertTrue(body.contains("\"status\":"));
        assertTrue(body.contains("\"path\":\"/api/"));
        assertFalse(body.contains("Exception"));
        assertFalse(body.contains("stackTrace"));
        assertFalse(body.contains("password"));
    }

    private static AggregatedInvoiceRecord record(String id, InvoiceStatus status, BigDecimal totalBam) {
        Invoice invoice = new Invoice(
                id,
                new Client("Client", "1234567890123", "client@example.test"),
                LocalDate.of(2026, 6, 23),
                "EUR",
                List.of(),
                totalBam,
                totalBam == null ? null : RateSource.API);
        return new AggregatedInvoiceRecord(
                id,
                invoice,
                status,
                List.of(),
                null,
                0,
                "message-" + id,
                "2026-06-23T10:00:00Z",
                "2026-06-23T10:00:01Z",
                1L);
    }

    private static Properties testProperties() {
        Properties properties = new Properties();
        properties.setProperty("http.host", "127.0.0.1");
        properties.setProperty("http.port", "0");
        properties.setProperty("http.base.path", "/api/");
        properties.setProperty("http.worker.threads", "4");
        properties.setProperty("http.shutdown.timeout.ms", "5000");
        properties.setProperty("redis.host", "127.0.0.1");
        properties.setProperty("redis.port", "6379");
        properties.setProperty("redis.database", "0");
        properties.setProperty("redis.connect.timeout.ms", "2000");
        properties.setProperty("redis.socket.timeout.ms", "2000");
        properties.setProperty("redis.pool.max.total", "16");
        properties.setProperty("redis.pool.max.idle", "8");
        properties.setProperty("redis.pool.min.idle", "1");
        properties.setProperty("redis.key.invoice.prefix", "invoice:");
        properties.setProperty("redis.key.client.prefix", "client:");
        properties.setProperty("redis.index.all", "invoices");
        properties.setProperty("redis.index.status.prefix", "invoices:status:");
        properties.setProperty("stats.average.scale", "2");
        return properties;
    }

    private static final class FakeRepository implements InvoiceQueryRepository {
        private List<AggregatedInvoiceRecord> records = List.of();
        private Optional<ClientInvoiceSummary> summary = Optional.empty();
        private long pendingCount;
        private InvoiceQueryRepositoryException failure;
        private RuntimeException runtimeFailure;

        @Override
        public List<AggregatedInvoiceRecord> findAll() throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return records;
        }

        @Override
        public List<AggregatedInvoiceRecord> findByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return records.stream().filter(record -> record.getStatus() == status).toList();
        }

        @Override
        public Optional<AggregatedInvoiceRecord> findById(String invoiceId) throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return records.stream().filter(record -> record.getInvoiceId().equals(invoiceId)).findFirst();
        }

        @Override
        public Optional<ClientInvoiceSummary> findClientSummaryByJib(String jib)
                throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return summary;
        }

        @Override
        public long countByStatus(InvoiceStatus status) throws InvoiceQueryRepositoryException {
            failIfNeeded();
            return pendingCount;
        }

        @Override
        public void close() {
        }

        private void failIfNeeded() throws InvoiceQueryRepositoryException {
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (failure != null) {
                throw failure;
            }
        }
    }
}
