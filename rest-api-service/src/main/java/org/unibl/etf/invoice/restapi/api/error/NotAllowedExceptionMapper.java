package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;

import jakarta.ws.rs.NotAllowedException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;

public final class NotAllowedExceptionMapper implements ExceptionMapper<NotAllowedException> {
    private final ApiErrorFactory errorFactory;

    @Context
    private UriInfo uriInfo;

    public NotAllowedExceptionMapper(Clock clock) {
        this.errorFactory = new ApiErrorFactory(clock);
    }

    @Override
    public Response toResponse(NotAllowedException exception) {
        return errorFactory.response(Response.Status.METHOD_NOT_ALLOWED, "HTTP method is not supported", uriInfo);
    }
}
