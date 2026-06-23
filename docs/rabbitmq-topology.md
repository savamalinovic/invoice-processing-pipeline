# RabbitMQ Topology

This project uses RabbitMQ with the native Java AMQP 0-9-1 client. Parser-side publishing is implemented, Enrichment consumes validated and retry-ready invoices, publishes enriched/retry/failed events, and uses the delayed retry topology for exchange-rate unavailability, and Approval consumes enriched invoices and publishes approved or pending-approval events.

## Infrastructure

- AMQP host: `127.0.0.1`
- AMQP port: `5672`
- Management UI port: `15672`
- Virtual host: `/invoice-processing`
- Application username: `invoice_app`
- Password: supplied externally, never committed or hardcoded
- Java client artifact: `com.rabbitmq:amqp-client`

## Exchange

The invoice workflow uses one durable topic exchange named `invoices.events`. The Parser publisher declares this durable topic exchange, but it does not declare consumer queues.

## Semantic Mapping

The assignment's MQ topic names are represented as RabbitMQ routing keys. Publishers publish persistent JSON `InvoiceEvent` messages to `invoices.events`, and consumers consume from queues, not directly from the exchange.

Parser is currently the publisher for:

- `invoices.validated`
- `invoices.rejected`

Enrichment publishes:

- `invoices.enriched`
- `invoices.retry`
- `invoices.failed`

Approval publishes:

- `invoices.approved`
- `invoices.pending_approval`

Approval-client publishes manual decisions to:

- `invoices.approved`
- `invoices.rejected`

## Bindings

| Queue | Binding routing key |
| --- | --- |
| `q.enrichment.validated` | `invoices.validated` |
| `q.approval.enriched` | `invoices.enriched` |
| `q.approval-client.pending` | `invoices.pending_approval` |
| `q.aggregator.events` | `invoices.validated` |
| `q.aggregator.events` | `invoices.rejected` |
| `q.aggregator.events` | `invoices.enriched` |
| `q.aggregator.events` | `invoices.retry` |
| `q.aggregator.events` | `invoices.failed` |
| `q.aggregator.events` | `invoices.pending_approval` |
| `q.aggregator.events` | `invoices.approved` |
| `q.enrichment.retry.delay` | `invoices.retry` |
| `q.enrichment.retry.ready` | `invoices.retry.ready` |

## Publish/Subscribe Behavior

The Aggregator has its own queue, and processing services have their own queues. Because each queue receives its own copy of a matching event, a processing service and the Aggregator can both receive the same event without competing with each other. Multiple consumers on the same queue compete for messages instead of each receiving a copy.

## Retry Topology

The `invoices.retry` routing key is routed to `q.enrichment.retry.delay`, which is owned and declared by Enrichment. The delay queue uses configurable `x-message-ttl` from `rabbitmq.retry.delay.ms`, defaulting to 10 seconds. Its dead-letter configuration routes expired messages back to `invoices.events` using `invoices.retry.ready`, and the Enrichment retry-ready consumer consumes `q.enrichment.retry.ready`.

No delayed-message plugin is required. The delayed message keeps its `RETRY` `InvoiceEvent` status and retry count; `invoices.retry.ready` means only that the broker delay has elapsed. `invoices.retry` is externally observable, while `invoices.retry.ready` is an Enrichment-internal transport signal.

Expected exchange-rate API failures use this delayed retry topology instead of an immediate RabbitMQ requeue loop. The original source delivery is acknowledged only after the retry or failed event is confirmed and routable, so responsibility has moved to the next durable queue.

RabbitMQ treats queue arguments as part of queue identity. Changing `rabbitmq.retry.delay.ms` later changes the `x-message-ttl` argument, so an existing `q.enrichment.retry.delay` declaration may become incompatible. The service must fail clearly in that case; operators should manually delete the empty delay queue before restart or introduce a new queue name. Production shared queues are never deleted automatically.

## Reliability Decisions

Publisher code uses a durable exchange, persistent JSON messages, mandatory publishing and publisher confirms. Future consumers must use durable, non-exclusive, non-auto-delete queues; manual acknowledgments; and finite configurable prefetch. Failed processing must not be acknowledged as successful. Message IDs and invoice IDs should support idempotent handling.

Consuming services own and declare their durable queues and bindings. Consumers should be started, or topology should be provisioned, before producers publish. Mandatory publishing catches the case where no queue matches a routing key, but it cannot prove that every intended subscriber queue exists.

Publisher confirms and mandatory returns solve different problems. Publisher confirms show whether the broker accepted the publish; mandatory returns show that a mandatory message could not be routed to any queue. The publisher checks both and does not retry automatically.

Parser waits for broker confirmation before a later complete Parser workflow may send `ACCEPTED` back to Watcher.

Enrichment waits for broker confirmation and checks mandatory returns before reporting publish success. `invoices.retry` should be routable after Enrichment publisher startup because the publisher declares the delay queue and binding. `invoices.enriched` and `invoices.failed` may be unroutable until Approval or Aggregator queues are provisioned; that is reported as a publication failure instead of weakening mandatory publishing. Publication failure requeues the source delivery, which gives at-least-once delivery and can produce duplicate downstream events if the publish actually succeeded but source acknowledgment was lost.

Approval waits for broker confirmation and checks mandatory returns before reporting publish success. It declares only the durable shared exchange for publishing and does not declare `q.approval-client.pending`, `q.aggregator.events` or any other downstream service-owned queue. `invoices.pending_approval` may be unroutable until Approval-client topology exists, and `invoices.approved` may be unroutable until Aggregator topology exists. Mandatory publishing proves at least one queue matched the routing key; it does not prove that every intended subscriber queue exists.

Approval acknowledges an `invoices.enriched` source delivery only after the outgoing `invoices.approved` or `invoices.pending_approval` event is confirmed and not returned. Publisher failure after consuming the enriched delivery causes immediate source requeue, so Approval delivery is at least once and duplicate downstream Approval-created events are possible if publication succeeded but source acknowledgment was lost. Approved and pending-approval events receive fresh message IDs; the invoice ID remains the business correlation identifier.

## Enrichment Validated Consumer

Enrichment owns and idempotently declares the durable `q.enrichment.validated` queue, then binds it to `invoices.events` with the `invoices.validated` routing key. The consumer uses manual acknowledgments and only acknowledges a delivery after the injected handler returns successfully.

Malformed JSON, incompatible routing keys, wrong event statuses, missing invoices and missing message IDs are rejected without requeue because immediate redelivery would repeat the same failure. Handler-declared permanent failures are also rejected without requeue. Expected rate-API failures publish `RETRY` or `FAILED`; handler-declared publication or unexpected infrastructure failures use immediate requeue.

The consumer uses one long-lived connection and one channel per configured consumer registration. Each channel has finite configurable prefetch, so maximum in-flight work is approximately `consumer count * prefetch`, depending on broker scheduling.

## Enrichment Retry-Ready Consumer

Enrichment owns and idempotently declares the durable `q.enrichment.retry.ready` queue, then binds it to `invoices.events` with the `invoices.retry.ready` routing key. The JSON event status remains `RETRY`; `invoices.retry.ready` is a transport signal that the broker delay elapsed, not a separate `InvoiceStatus`.

Retry-ready deliveries are accepted only when the routing key is `invoices.retry.ready`, status is `RETRY`, retry count is positive, message ID is nonblank, and invoice is present. The same enrichment handler processes validated and retry-ready deliveries.

## Approval Enriched Consumer

Approval owns and idempotently declares the durable `q.approval.enriched` queue, then binds it to `invoices.events` with the `invoices.enriched` routing key. The consumer uses manual acknowledgments, finite configurable prefetch and one channel per configured consumer registration.

Enriched deliveries are accepted only when the routing key is `invoices.enriched`, status is `ENRICHED`, message ID is nonblank, invoice is present and invoice ID is nonblank. Malformed JSON and incompatible deliveries are rejected without requeue before handler invocation. Handler-declared permanent failures are rejected without requeue. Handler-declared temporary failures, including outgoing publication failure, are nacked with requeue.

## Approval-Client Pending Consumer

Approval-client owns and idempotently declares durable queue `q.approval-client.pending`, then binds it to `invoices.events` with routing key `invoices.pending_approval`. It consumes with manual acknowledgments, one consumer channel and finite configurable prefetch.

Valid `PENDING_APPROVAL` deliveries are registered as local pending requests and intentionally remain unacknowledged while a human decision is outstanding. The incoming event `messageId` is the local request ID. Prefetch bounds the number of pending deliveries a client instance can hold at once, and multiple Approval-client instances compete for deliveries from the shared queue.

Manual approval publishes an `APPROVED` event to `invoices.approved`; manual rejection publishes a `REJECTED` event to `invoices.rejected` and requires a nonblank reason. Approval-client uses persistent mandatory JSON publication with publisher confirms and checks mandatory returns. The original `invoices.pending_approval` delivery is acknowledged only after the outgoing decision publication is confirmed and routable.

If decision publication fails, the pending delivery remains unacknowledged and the user can retry the decision. If publication succeeds but the source ACK fails, the outcome is uncertain under at-least-once delivery and duplicate decision events are possible after redelivery. On shutdown, unresolved deliveries are left unacknowledged and RabbitMQ requeues them when the consumer channel closes.

## Aggregator Lifecycle Consumer

Aggregator owns and idempotently declares durable queue `q.aggregator.events`, then binds it to lifecycle routing keys `invoices.validated`, `invoices.rejected`, `invoices.enriched`, `invoices.retry`, `invoices.failed`, `invoices.pending_approval` and `invoices.approved`. The queue provides a durable sink for lifecycle output routes so publishers can route mandatory messages while Aggregator independently builds REST-facing state. It is not bound to `invoices.retry.ready` because that key is an Enrichment-internal delay-completion signal, not a lifecycle event.

Aggregator consumes with manual acknowledgments, one long-lived RabbitMQ connection, one channel per configured consumer registration, finite configurable prefetch and no per-message thread creation. Malformed JSON, unsupported routing keys, status/routing mismatches, missing message IDs, invalid event timestamps, missing invoices, missing invoice IDs and negative retry counts are rejected without requeue before Redis processing. Repository outcomes CREATED, UPDATED, DUPLICATE, STALE and NO_CHANGE are acknowledged because each was deliberately evaluated or already processed. Redis or temporary infrastructure failures are nacked with requeue; permanently invalid event data is rejected without requeue.

Events for the same invoice can arrive concurrently across consumer channels. Aggregator does not rely on RabbitMQ preserving invoice ordering across multiple consumers; Redis optimistic transactions, exact message-id idempotency and the deterministic reducer protect state integrity. Older valid events may be classified as STALE and acknowledged.

## Connection Model

Each running service should use one long-lived RabbitMQ connection. Parser publishing uses one long-lived connection, and each concurrent publish call uses its own channel. Channels are lightweight, but they must not be shared unsafely across concurrent publishing threads. Resources are closed during graceful shutdown.
