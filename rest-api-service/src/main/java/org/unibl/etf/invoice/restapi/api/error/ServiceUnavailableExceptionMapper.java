package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;

import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;

import org.unibl.etf.invoice.restapi.service.RestServiceUnavailableException;

public final class ServiceUnavailableExceptionMapper implements ExceptionMapper<RestServiceUnavailableException> {
    private final ApiErrorFactory errorFactory;

    @Context
    private UriInfo uriInfo;

    public ServiceUnavailableExceptionMapper(Clock clock) {
        this.errorFactory = new ApiErrorFactory(clock);
    }

    @Override
    public Response toResponse(RestServiceUnavailableException exception) {
        return errorFactory.response(
                Response.Status.SERVICE_UNAVAILABLE,
                "Invoice data is temporarily unavailable",
                uriInfo);
    }
}
