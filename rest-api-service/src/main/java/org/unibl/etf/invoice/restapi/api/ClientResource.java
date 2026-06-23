package org.unibl.etf.invoice.restapi.api;

import java.util.Objects;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.inject.Inject;

import org.unibl.etf.invoice.restapi.api.model.ClientSummaryResponse;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

@Path("clients")
@Produces(MediaType.APPLICATION_JSON)
public class ClientResource {
    private final InvoiceQueryService service;

    @Inject
    public ClientResource(InvoiceQueryService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GET
    @Path("{jib}/summary")
    public Response summary(@PathParam("jib") String jib) {
        ClientSummaryResponse response = service.getClientSummary(jib);
        return Response.ok(response).build();
    }
}
