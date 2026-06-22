# RabbitMQ Topology

This project uses RabbitMQ with the native Java AMQP 0-9-1 client. The broker connection, publisher, consumer and topology-declaration code will be implemented in later steps.

## Infrastructure

- AMQP host: `127.0.0.1`
- AMQP port: `5672`
- Management UI port: `15672`
- Virtual host: `/invoice-processing`
- Application username: `invoice_app`
- Password: supplied externally, never committed or hardcoded
- Java client artifact: `com.rabbitmq:amqp-client`

## Exchange

The invoice workflow uses one durable topic exchange named `invoices.events`.

## Semantic Mapping

The assignment's MQ topic names are represented as RabbitMQ routing keys. Publishers will publish persistent JSON events to `invoices.events`, and consumers will consume from queues, not directly from the exchange.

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

Later implementation must use a durable exchange; durable, non-exclusive, non-auto-delete queues; persistent JSON messages; manual consumer acknowledgments; finite configurable prefetch; and publisher confirms. Failed processing must not be acknowledged as successful. Message IDs and invoice IDs should support idempotent handling.

## Connection Model

Each running service should use one long-lived RabbitMQ connection. Channels are lightweight, but they must not be shared unsafely across concurrent publishing threads. Resources are closed during graceful shutdown.
