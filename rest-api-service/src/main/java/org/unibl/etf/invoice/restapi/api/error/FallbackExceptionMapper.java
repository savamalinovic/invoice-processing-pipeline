package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;

public final class FallbackExceptionMapper implements ExceptionMapper<RuntimeException> {
    private static final Logger LOGGER = LoggerFactory.getLogger(FallbackExceptionMapper.class);

    private final ApiErrorFactory errorFactory;

    @Context
    private UriInfo uriInfo;

    public FallbackExceptionMapper(Clock clock) {
        this.errorFactory = new ApiErrorFactory(clock);
    }

    @Override
    public Response toResponse(RuntimeException exception) {
        LOGGER.error("Unexpected request-processing error", exception);
        return errorFactory.response(
                Response.Status.INTERNAL_SERVER_ERROR,
                "Unexpected request-processing error",
                uriInfo);
    }
}
