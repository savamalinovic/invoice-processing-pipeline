package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;

import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;

import org.unibl.etf.invoice.restapi.service.InvalidRequestException;

public final class InvalidRequestExceptionMapper implements ExceptionMapper<InvalidRequestException> {
    private final ApiErrorFactory errorFactory;

    @Context
    private UriInfo uriInfo;

    public InvalidRequestExceptionMapper(Clock clock) {
        this.errorFactory = new ApiErrorFactory(clock);
    }

    @Override
    public Response toResponse(InvalidRequestException exception) {
        return errorFactory.response(Response.Status.BAD_REQUEST, exception.getMessage(), uriInfo);
    }
}
