package org.unibl.etf.invoice.restapi.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.aggregation.json.AggregatedInvoiceRecordJsonCodec;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.restapi.config.RestApiConfig;
import org.unibl.etf.invoice.restapi.repository.RedisInvoiceQueryRepository;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

class RestApiServerRedisIntegrationTest {
    private final AggregatedInvoiceRecordJsonCodec codec = new AggregatedInvoiceRecordJsonCodec();
    private final List<String> exactKeysToDelete = new ArrayList<>();
    private RestApiConfig config;
    private RedisInvoiceQueryRepository repository;
    private RestApiServer server;
    private JedisPool cleanupPool;
    private String invoicePrefix;
    private String clientPrefix;
    private String allIndex;
    private String statusPrefix;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(Boolean.getBoolean("redis.integration.tests") && Boolean.getBoolean("rest.integration.tests"));
        String testId = UUID.randomUUID().toString();
        invoicePrefix = "invoice:rest-http-test:" + testId + ":";
        clientPrefix = "client:rest-http-test:" + testId + ":";
        allIndex = "invoices:rest-http-test:" + testId;
        statusPrefix = "invoices:status:rest-http-test:" + testId + ":";
        exactKeysToDelete.add(allIndex);
        config = RestApiConfig.forTesting(properties(), name -> System.getenv(name));
        repository = new RedisInvoiceQueryRepository(config, codec);
        cleanupPool = cleanupPool(config);
        seedRecord(record("INV-HTTP-1", InvoiceStatus.APPROVED, new BigDecimal("25.00")), 1000.0);
        seedRecord(record("INV-HTTP-2", InvoiceStatus.PENDING_APPROVAL, null), 2000.0);
        seedSummary("1234567890123");
        server = new RestApiServer(config, new InvoiceQueryService(repository, 2), Clock.systemUTC(), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.actualPort() + "/api";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
        }
        if (repository != null) {
            repository.close();
        }
        if (cleanupPool != null) {
            try (Jedis jedis = cleanupPool.getResource()) {
                for (String key : exactKeysToDelete) {
                    jedis.del(key);
                }
            }
            cleanupPool.close();
        }
    }

    @Test
    void realHttpServerReadsRealRedisProjection() throws Exception {
        assertBody("/invoices", "\"invoiceId\":\"INV-HTTP-2\"");
        assertBody("/invoices?status=approved", "\"invoiceId\":\"INV-HTTP-1\"");
        assertBody("/invoices/INV-HTTP-1", "\"status\":\"APPROVED\"");
        assertBody("/clients/1234567890123/summary", "\"totalBAM\":25.00");
        assertBody("/stats", "\"averageBAM\":25.00");
        assertEquals(404, get("/invoices/MISSING").statusCode());
    }

    private void assertBody(String path, String expected) throws Exception {
        HttpResponse<String> response = get(path);
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains(expected), response.body());
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(3))
                .header("Accept", "application/json")
                .GET()
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void seedRecord(AggregatedInvoiceRecord record, double score) throws Exception {
        String invoiceKey = invoicePrefix + record.getInvoiceId();
        String statusKey = statusPrefix + record.getStatus().name();
        exactKeysToDelete.add(invoiceKey);
        exactKeysToDelete.add(statusKey);
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.set(invoiceKey, new String(codec.serialize(record), StandardCharsets.UTF_8));
            jedis.zadd(allIndex, score, record.getInvoiceId());
            jedis.zadd(statusKey, score, record.getInvoiceId());
        }
    }

    private void seedSummary(String jib) {
        exactKeysToDelete.add(clientPrefix + jib);
        try (Jedis jedis = cleanupPool.getResource()) {
            jedis.hset(clientPrefix + jib, Map.of(
                    "totalBAM", "25.00",
                    "count", "1",
                    "lastInvoiceId", "INV-HTTP-1",
                    "lastUpdated", "2026-06-23T10:00:00Z"));
        }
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

    private Properties properties() {
        Properties properties = new Properties();
        properties.setProperty("http.host", "127.0.0.1");
        properties.setProperty("http.port", "8080");
        properties.setProperty("http.base.path", "/api/");
        properties.setProperty("http.worker.threads", "4");
        properties.setProperty("http.shutdown.timeout.ms", "5000");
        properties.setProperty("redis.host", System.getProperty("redis.host", "127.0.0.1"));
        properties.setProperty("redis.port", System.getProperty("redis.port", "6379"));
        properties.setProperty("redis.database", System.getProperty("redis.database", "0"));
        properties.setProperty("redis.connect.timeout.ms", "2000");
        properties.setProperty("redis.socket.timeout.ms", "2000");
        properties.setProperty("redis.pool.max.total", "16");
        properties.setProperty("redis.pool.max.idle", "8");
        properties.setProperty("redis.pool.min.idle", "1");
        properties.setProperty("redis.key.invoice.prefix", invoicePrefix);
        properties.setProperty("redis.key.client.prefix", clientPrefix);
        properties.setProperty("redis.index.all", allIndex);
        properties.setProperty("redis.index.status.prefix", statusPrefix);
        properties.setProperty("stats.average.scale", "2");
        return properties;
    }

    private static JedisPool cleanupPool(RestApiConfig config) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(4);
        DefaultJedisClientConfig.Builder builder = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(config.getRedisConnectTimeoutMs())
                .socketTimeoutMillis(config.getRedisSocketTimeoutMs())
                .database(config.getRedisDatabase());
        config.getRedisPassword().ifPresent(builder::password);
        return new JedisPool(poolConfig, new HostAndPort(config.getRedisHost(), config.getRedisPort()), builder.build());
    }
}
