# RabbitMQ Topology

This project uses RabbitMQ with the native Java AMQP 0-9-1 client. Parser-side publishing is implemented, and Enrichment now has the consumer transport foundation for validated invoices. Full workflow orchestration will be implemented in later steps.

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

The `invoices.retry` routing key is routed to `q.enrichment.retry.delay`. That delay queue will later use a configurable message TTL. After the TTL expires, its dead-letter configuration routes the message back to `invoices.events` using `invoices.retry.ready`, and Enrichment consumes `q.enrichment.retry.ready`.

No delayed-message plugin is required. The exact TTL and dead-letter exchange configuration will be implemented later.

## Reliability Decisions

Publisher code uses a durable exchange, persistent JSON messages, mandatory publishing and publisher confirms. Future consumers must use durable, non-exclusive, non-auto-delete queues; manual acknowledgments; and finite configurable prefetch. Failed processing must not be acknowledged as successful. Message IDs and invoice IDs should support idempotent handling.

Consuming services own and declare their durable queues and bindings. Consumers should be started, or topology should be provisioned, before producers publish. Mandatory publishing catches the case where no queue matches a routing key, but it cannot prove that every intended subscriber queue exists.

Publisher confirms and mandatory returns solve different problems. Publisher confirms show whether the broker accepted the publish; mandatory returns show that a mandatory message could not be routed to any queue. The publisher checks both and does not retry automatically.

Parser waits for broker confirmation before a later complete Parser workflow may send `ACCEPTED` back to Watcher.

## Enrichment Validated Consumer

Enrichment owns and idempotently declares the durable `q.enrichment.validated` queue, then binds it to `invoices.events` with the `invoices.validated` routing key. The consumer uses manual acknowledgments and only acknowledges a delivery after the injected handler returns successfully.

Malformed JSON, incompatible routing keys, wrong event statuses, missing invoices and missing message IDs are rejected without requeue because immediate redelivery would repeat the same failure. Handler-declared permanent failures are also rejected without requeue. Handler-declared temporary failures can use immediate requeue, but expected future rate-API failures must use the delayed retry topology instead of repeated immediate redelivery.

The consumer uses one long-lived connection and one channel per configured consumer registration. Each channel has finite configurable prefetch, so maximum in-flight work is approximately `consumer count * prefetch`, depending on broker scheduling.

## Connection Model

Each running service should use one long-lived RabbitMQ connection. Parser publishing uses one long-lived connection, and each concurrent publish call uses its own channel. Channels are lightweight, but they must not be shared unsafely across concurrent publishing threads. Resources are closed during graceful shutdown.
