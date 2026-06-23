package org.unibl.etf.invoice.restapi.api;

import java.io.IOException;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.ext.Provider;

@Provider
public final class SafeAccessLogFilter implements ContainerRequestFilter, ContainerResponseFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(SafeAccessLogFilter.class);
    private static final String START_NANOS_PROPERTY = SafeAccessLogFilter.class.getName() + ".startNanos";

    private final String routePrefix;

    public SafeAccessLogFilter(String basePath) {
        Objects.requireNonNull(basePath, "basePath must not be null");
        String normalized = basePath.endsWith("/") && basePath.length() > 1
                ? basePath.substring(0, basePath.length() - 1)
                : basePath;
        this.routePrefix = normalized;
    }

    @Override
    public void filter(ContainerRequestContext requestContext) throws IOException {
        requestContext.setProperty(START_NANOS_PROPERTY, System.nanoTime());
    }

    @Override
    public void filter(ContainerRequestContext requestContext, ContainerResponseContext responseContext)
            throws IOException {
        if (responseContext.getHeaderString(HttpHeaders.CONTENT_TYPE) == null) {
            responseContext.setEntity(
                    responseContext.getEntity(),
                    responseContext.getEntityAnnotations(),
                    MediaType.APPLICATION_JSON_TYPE);
        }
        long durationMs = 0L;
        Object start = requestContext.getProperty(START_NANOS_PROPERTY);
        if (start instanceof Long startNanos) {
            durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        }
        LOGGER.info(
                "HTTP request method={} route={} status={} durationMs={}",
                requestContext.getMethod(),
                routeCategory(requestContext.getUriInfo().getPath(false)),
                responseContext.getStatus(),
                durationMs);
    }

    private String routeCategory(String path) {
        String normalized = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (normalized.equals("invoices") || normalized.equals("invoices/")) {
            return routePrefix + "/invoices";
        }
        if (normalized.startsWith("invoices/") && normalized.indexOf('/', "invoices/".length()) < 0) {
            return routePrefix + "/invoices/{id}";
        }
        if (normalized.equals("stats") || normalized.equals("stats/")) {
            return routePrefix + "/stats";
        }
        if (isClientSummaryPath(normalized)) {
            return routePrefix + "/clients/{jib}/summary";
        }
        return "unknown";
    }

    private static boolean isClientSummaryPath(String path) {
        String[] parts = path.split("/");
        return parts.length == 3 && "clients".equals(parts[0]) && "summary".equals(parts[2]);
    }
}
