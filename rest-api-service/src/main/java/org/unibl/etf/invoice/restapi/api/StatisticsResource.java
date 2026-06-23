package org.unibl.etf.invoice.restapi.api;

import java.util.Objects;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.inject.Inject;

import org.unibl.etf.invoice.restapi.api.model.InvoiceStatisticsResponse;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

@Path("stats")
@Produces(MediaType.APPLICATION_JSON)
public class StatisticsResource {
    private final InvoiceQueryService service;

    @Inject
    public StatisticsResource(InvoiceQueryService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GET
    public Response statistics() {
        InvoiceStatisticsResponse response = service.getStatistics();
        return Response.ok(response).build();
    }
}
