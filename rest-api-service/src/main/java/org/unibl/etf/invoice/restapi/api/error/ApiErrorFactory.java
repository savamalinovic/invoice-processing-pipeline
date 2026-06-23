package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;

import org.unibl.etf.invoice.restapi.api.model.ApiErrorResponse;

final class ApiErrorFactory {
    private final Clock clock;

    ApiErrorFactory(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    Response response(Response.Status status, String message, UriInfo uriInfo) {
        ApiErrorResponse body = new ApiErrorResponse(
                Instant.now(clock).toString(),
                status.getStatusCode(),
                status.getReasonPhrase(),
                message,
                safePath(uriInfo));
        return Response.status(status)
                .entity(body)
                .build();
    }

    private static String safePath(UriInfo uriInfo) {
        if (uriInfo == null || uriInfo.getRequestUri() == null) {
            return "";
        }
        return uriInfo.getRequestUri().getPath();
    }
}
