package org.unibl.etf.invoice.common.messaging;

public final class RabbitMqTopology {
    public static final String EVENTS_EXCHANGE = "invoices.events";
    public static final String EVENTS_EXCHANGE_TYPE = "topic";

    public static final String ROUTING_VALIDATED = "invoices.validated";
    public static final String ROUTING_REJECTED = "invoices.rejected";
    public static final String ROUTING_ENRICHED = "invoices.enriched";
    public static final String ROUTING_RETRY = "invoices.retry";
    public static final String ROUTING_FAILED = "invoices.failed";
    public static final String ROUTING_PENDING_APPROVAL = "invoices.pending_approval";
    public static final String ROUTING_APPROVED = "invoices.approved";
    public static final String ROUTING_RETRY_READY = "invoices.retry.ready";

    public static final String QUEUE_ENRICHMENT_VALIDATED = "q.enrichment.validated";
    public static final String QUEUE_ENRICHMENT_RETRY_DELAY = "q.enrichment.retry.delay";
    public static final String QUEUE_ENRICHMENT_RETRY_READY = "q.enrichment.retry.ready";
    public static final String QUEUE_APPROVAL_ENRICHED = "q.approval.enriched";
    public static final String QUEUE_APPROVAL_CLIENT_PENDING = "q.approval-client.pending";
    public static final String QUEUE_AGGREGATOR_EVENTS = "q.aggregator.events";

    private RabbitMqTopology() {
    }
}
