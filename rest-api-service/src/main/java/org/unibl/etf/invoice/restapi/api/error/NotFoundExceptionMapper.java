package org.unibl.etf.invoice.restapi.api.error;

import java.time.Clock;

import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;

import org.unibl.etf.invoice.restapi.service.RestResourceNotFoundException;

public final class NotFoundExceptionMapper implements ExceptionMapper<Throwable> {
    private final ApiErrorFactory errorFactory;

    @Context
    private UriInfo uriInfo;

    public NotFoundExceptionMapper(Clock clock) {
        this.errorFactory = new ApiErrorFactory(clock);
    }

    @Override
    public Response toResponse(Throwable exception) {
        return errorFactory.response(Response.Status.NOT_FOUND, "Resource not found", uriInfo);
    }

    public static final class ResourceNotFoundMapper implements ExceptionMapper<RestResourceNotFoundException> {
        private final ApiErrorFactory errorFactory;

        @Context
        private UriInfo uriInfo;

        public ResourceNotFoundMapper(Clock clock) {
            this.errorFactory = new ApiErrorFactory(clock);
        }

        @Override
        public Response toResponse(RestResourceNotFoundException exception) {
            return errorFactory.response(Response.Status.NOT_FOUND, exception.getMessage(), uriInfo);
        }
    }

    public static final class JerseyNotFoundMapper implements ExceptionMapper<NotFoundException> {
        private final ApiErrorFactory errorFactory;

        @Context
        private UriInfo uriInfo;

        public JerseyNotFoundMapper(Clock clock) {
            this.errorFactory = new ApiErrorFactory(clock);
        }

        @Override
        public Response toResponse(NotFoundException exception) {
            return errorFactory.response(Response.Status.NOT_FOUND, "Resource not found", uriInfo);
        }
    }
}
