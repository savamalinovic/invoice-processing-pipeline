package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;

import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;

import org.unibl.etf.invoice.restapi.service.CorruptProjectionException;

public final class CorruptProjectionExceptionMapper implements ExceptionMapper<CorruptProjectionException> {
    private final ApiErrorFactory errorFactory;

    @Context
    private UriInfo uriInfo;

    public CorruptProjectionExceptionMapper(Clock clock) {
        this.errorFactory = new ApiErrorFactory(clock);
    }

    @Override
    public Response toResponse(CorruptProjectionException exception) {
        return errorFactory.response(
                Response.Status.INTERNAL_SERVER_ERROR,
                "Stored invoice projection is corrupt",
                uriInfo);
    }
}
