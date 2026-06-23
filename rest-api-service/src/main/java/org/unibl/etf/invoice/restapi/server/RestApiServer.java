package org.unibl.etf.invoice.restapi.server;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseFilter;
import org.glassfish.grizzly.GrizzlyFuture;
import org.glassfish.grizzly.http.server.HttpServer;
import org.glassfish.grizzly.http.server.NetworkListener;
import org.glassfish.grizzly.threadpool.ThreadPoolConfig;
import org.glassfish.hk2.utilities.binding.AbstractBinder;
import org.glassfish.jersey.grizzly2.httpserver.GrizzlyHttpServerFactory;
import org.glassfish.jersey.jackson.JacksonFeature;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.server.ServerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.restapi.api.ClientResource;
import org.unibl.etf.invoice.restapi.api.InvoiceResource;
import org.unibl.etf.invoice.restapi.api.RestJsonObjectMapperProvider;
import org.unibl.etf.invoice.restapi.api.SafeAccessLogFilter;
import org.unibl.etf.invoice.restapi.api.StatisticsResource;
import org.unibl.etf.invoice.restapi.api.error.CorruptProjectionExceptionMapper;
import org.unibl.etf.invoice.restapi.api.error.FallbackExceptionMapper;
import org.unibl.etf.invoice.restapi.api.error.InvalidRequestExceptionMapper;
import org.unibl.etf.invoice.restapi.api.error.NotAllowedExceptionMapper;
import org.unibl.etf.invoice.restapi.api.error.NotFoundExceptionMapper;
import org.unibl.etf.invoice.restapi.api.error.ServiceUnavailableExceptionMapper;
import org.unibl.etf.invoice.restapi.config.RestApiConfig;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

public final class RestApiServer implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(RestApiServer.class);

    private final RestApiConfig config;
    private final InvoiceQueryService service;
    private final Clock clock;
    private final Integer portOverride;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile HttpServer server;

    public RestApiServer(RestApiConfig config, InvoiceQueryService service, Clock clock) {
        this(config, service, clock, null);
    }

    RestApiServer(RestApiConfig config, InvoiceQueryService service, Clock clock, Integer portOverride) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.portOverride = portOverride;
    }

    public void start() throws IOException {
        if (closed.get()) {
            throw new IllegalStateException("REST API server is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("REST API server is already started");
        }

        HttpServer created = null;
        try {
            ResourceConfig resourceConfig = resourceConfig();
            URI baseUri = baseUri();
            created = GrizzlyHttpServerFactory.createHttpServer(baseUri, resourceConfig, false);
            configureWorkerThreads(created);
            created.start();
            server = created;
            LOGGER.info("REST API HTTP server bound uri={}", baseUri);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("HTTP server startup failure uri={}", baseUri(), e);
            if (created != null) {
                created.shutdownNow();
            }
            started.set(false);
            throw e;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        HttpServer current = server;
        if (current == null) {
            return;
        }
        LOGGER.debug("REST API HTTP server graceful shutdown starting timeoutMs={}", config.getHttpShutdownTimeoutMs());
        try {
            GrizzlyFuture<HttpServer> shutdown = current.shutdown(
                    config.getHttpShutdownTimeoutMs(),
                    TimeUnit.MILLISECONDS);
            shutdown.get(config.getHttpShutdownTimeoutMs() + 1000L, TimeUnit.MILLISECONDS);
            LOGGER.info("REST API HTTP server stopped");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.error("REST API HTTP server shutdown interrupted", e);
            current.shutdownNow();
        } catch (Exception e) {
            LOGGER.error("REST API HTTP server shutdown failure", e);
            current.shutdownNow();
        }
    }

    int actualPort() {
        HttpServer current = server;
        if (current == null) {
            return -1;
        }
        NetworkListener listener = current.getListener("grizzly");
        if (listener != null) {
            return listener.getPort();
        }
        return current.getListeners().isEmpty() ? -1 : current.getListeners().iterator().next().getPort();
    }

    private ResourceConfig resourceConfig() {
        ResourceConfig resourceConfig = new ResourceConfig();
        resourceConfig.property(ServerProperties.WADL_FEATURE_DISABLE, true);
        resourceConfig.register(InvoiceResource.class);
        resourceConfig.register(ClientResource.class);
        resourceConfig.register(StatisticsResource.class);
        resourceConfig.register(new AbstractBinder() {
            @Override
            protected void configure() {
                bind(service).to(InvoiceQueryService.class);
            }
        });
        resourceConfig.register(JacksonFeature.class);
        resourceConfig.register(new RestJsonObjectMapperProvider());
        resourceConfig.register(
                new SafeAccessLogFilter(config.getHttpBasePath()),
                ContainerRequestFilter.class,
                ContainerResponseFilter.class);
        resourceConfig.register(new InvalidRequestExceptionMapper(clock));
        resourceConfig.register(new NotFoundExceptionMapper.ResourceNotFoundMapper(clock));
        resourceConfig.register(new NotFoundExceptionMapper.JerseyNotFoundMapper(clock));
        resourceConfig.register(new NotAllowedExceptionMapper(clock));
        resourceConfig.register(new ServiceUnavailableExceptionMapper(clock));
        resourceConfig.register(new CorruptProjectionExceptionMapper(clock));
        resourceConfig.register(new FallbackExceptionMapper(clock));
        return resourceConfig;
    }

    private URI baseUri() {
        if (portOverride == null) {
            return config.httpBaseUri();
        }
        try {
            return new URI("http", null, config.getHttpHost(), portOverride, config.getHttpBasePath(), null, null);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Configured HTTP endpoint is invalid", e);
        }
    }

    private void configureWorkerThreads(HttpServer created) {
        ThreadPoolConfig threadPoolConfig = ThreadPoolConfig.defaultConfig()
                .setPoolName("rest-api-worker")
                .setCorePoolSize(config.getHttpWorkerThreads())
                .setMaxPoolSize(config.getHttpWorkerThreads());
        for (NetworkListener listener : created.getListeners()) {
            listener.getTransport().setWorkerThreadPoolConfig(threadPoolConfig);
        }
    }
}
