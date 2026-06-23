package org.unibl.etf.invoice.restapi.api;

import java.util.List;
import java.util.Objects;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.inject.Inject;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.restapi.service.InvoiceQueryService;

@Path("invoices")
@Produces(MediaType.APPLICATION_JSON)
public class InvoiceResource {
    private final InvoiceQueryService service;

    @Inject
    public InvoiceResource(InvoiceQueryService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GET
    public Response list(@QueryParam("status") String status) {
        List<AggregatedInvoiceRecord> records = service.getInvoices(status);
        return Response.ok(records).build();
    }

    @GET
    @Path("{id}")
    public Response detail(@PathParam("id") String invoiceId) {
        return Response.ok(service.getInvoice(invoiceId)).build();
    }
}
