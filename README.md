# Invoice Processing System

University Java project skeleton for an invoice processing system built as a Maven multi-module application.

Most service business logic has not been implemented yet. The current repository contains the initial module structure, minimal runnable entry points, the shared domain model, shared InvoiceEvent JSON contract, SHA-256 utility and TCP frame codecs in `common`, the connected Parser invoice-processing workflow, Watcher folder monitoring and TCP delivery, local validator business rules, Java RMI exposure for the Validator service, and a Parser-side RMI client.

RabbitMQ topology decisions are documented. Parser publishing is implemented, and Enrichment now has the consumer transport foundation for validated invoices plus publisher support for enriched, retry and failed events. Business enrichment is not connected yet.

## Modules

| Module | Purpose |
| --- | --- |
| `common` | Shared invoice domain model, RMI contracts, RabbitMQ topology constants, InvoiceEvent JSON contract, SHA-256 helper, and tested TCP frame/ACK codecs. |
| `watcher-service` | Folder-monitoring workflow that buffers XML invoice files, sends stable files to Parser over TCP, and moves accepted files to processed storage. |
| `parser-service` | Complete Parser workflow: TCP intake, SHA-256 check, secure XML parsing, Redis duplicate registration, Validator RMI call, and confirmed RabbitMQ publication. |
| `validator-service` | Local invoice validation rules exposed through Java RMI. |
| `enrichment-service` | RabbitMQ consumer foundation for validated invoices and publisher support for enriched, retry and failed events; enrichment business logic is not implemented yet. |
| `approval-service` | Approval service skeleton. |
| `approval-client` | Approval client skeleton. |
| `aggregator-service` | Aggregator service skeleton. |
| `monitor-client` | Monitor client skeleton. |
| `rest-api-service` | REST API service skeleton. |
| `invoice-generator` | Invoice generator skeleton. |

## Prerequisites

- Java 21
- WSL

## Build

```bash
./mvnw clean verify
```

## Validator RMI

The Validator service exposes validation over Java RMI. By default, it uses registry port `1099` and binds the service as `InvoiceValidationService`.

The Parser module includes `org.unibl.etf.invoice.parser.tools.ValidatorRmiSmokeApplication` as a development smoke-test utility for calling the remote Validator.

Secure XML parsing maps XML invoices into the shared `Invoice` model. Business validation remains the responsibility of the Validator service.

The shared TCP invoice frame codec, acknowledgment codec, and SHA-256 raw-byte utility are implemented and tested.

Parser TCP transport uses a bounded worker pool and is connected to the invoice-processing workflow. `ParserApplication` starts Redis duplicate registration, Validator RMI access, RabbitMQ publishing and the TCP server.

Parser processing order is: SHA-256 integrity check, secure XML parsing, invoice ID canonicalization, Redis duplicate registration, Validator RMI validation, `InvoiceEvent` construction, confirmed RabbitMQ publication, then TCP acknowledgment. Deduplication keys use `invoice:dedup:{id}` by default, and registration uses one atomic Redis `SET key value NX` operation. Redis unavailability is treated as infrastructure failure, not as "invoice is new".

The shared `InvoiceEvent` JSON contract is implemented in `common`. Parser publishes only `invoices.validated` and `invoices.rejected` events to the `invoices.events` exchange. Messages are persistent UTF-8 JSON, mandatory routing is enabled, and publisher confirms are required before publication is considered successful. RabbitMQ password comes from `RABBITMQ_PASSWORD` or `-Drabbitmq.password=...`.

Valid invoices and business-invalid invoices both receive `ACCEPTED` after confirmed, routable RabbitMQ publication. Business-invalid invoices are published to `invoices.rejected`. Duplicate invoices are discarded and also receive `ACCEPTED`. Infrastructure failures, malformed XML and integrity failures receive `REJECTED`.

Because mandatory publishing is enabled, RabbitMQ queues must already be bound for `invoices.validated` and `invoices.rejected` before Parser can successfully publish those events. Parser does not declare downstream consumer queues.

The Enrichment consumer transport owns and declares the durable `q.enrichment.validated` queue, binds it to `invoices.events` with `invoices.validated`, consumes with manual acknowledgments, and acknowledges only after its injected handler succeeds. Malformed or incompatible messages are rejected without requeue. Prefetch and consumer count are externally configurable through `enrichment.properties`, bounding in-flight work at approximately `consumer count * prefetch`.

The Enrichment publisher supports `invoices.enriched`, `invoices.retry` and `invoices.failed` events. It publishes persistent UTF-8 JSON `InvoiceEvent` messages with mandatory routing and publisher confirms. It also declares Enrichment-owned delayed retry topology: `invoices.retry` enters `q.enrichment.retry.delay`, waits for the configured queue TTL, and is dead-lettered back to the exchange with `invoices.retry.ready` for later Enrichment consumption. The default retry delay is 10 seconds. The runnable `EnrichmentApplication` remains a skeleton and does not start the consumer or publisher until real enrichment business logic is added.

Optional real-Redis integration tests are skipped during normal builds. Run them only when a Redis server is available:

```bash
./mvnw -pl parser-service -Dredis.integration.tests=true test
```

Use `-Dredis.password=...` or the `REDIS_PASSWORD` environment variable when the test Redis server requires authentication.

Optional RabbitMQ integration tests are skipped during normal builds. Run them only when RabbitMQ is available:

```bash
./mvnw -pl parser-service -Drabbitmq.integration.tests=true test
```

The Enrichment service also has optional RabbitMQ integration tests that use unique test queues and exchanges:

```bash
./mvnw -pl enrichment-service -Drabbitmq.integration.tests=true test
```

Watcher folder monitoring is implemented. It watches the configured inbox, also performs initial and periodic reconciliation scans, waits for XML files to become stable, sends each stable file through the Parser TCP client, and moves only matching `ACCEPTED` files to the configured processed folder.

Rejected, oversized, unstable, unreadable, communication-failed, or move-failed files remain in the inbox and are retried by later reconciliation scans after the configured retry delay. Delivery is currently at least once: if Parser accepts a file but the local move fails, Watcher will retry it later. Future duplicate protection belongs in Redis/idempotency logic.

## RabbitMQ

The project messaging decision uses RabbitMQ through the native Java AMQP 0-9-1 client. The planned local broker settings are AMQP port `5672`, management UI port `15672`, and virtual host `/invoice-processing`.

RabbitMQ topology is designed in [docs/rabbitmq-topology.md](docs/rabbitmq-topology.md). Parser publishing, the Enrichment validated-invoice consumer transport and the Enrichment event publisher are implemented; no broker password is stored in this repository.

## Logging

SLF4J and Logback are configured for implemented Watcher, Parser, Validator and Enrichment components. They log to the console and rolling service-specific files under `logs/` by default.

`LOG_DIR` overrides the log directory, and `LOG_LEVEL` overrides the default `INFO` production level. Future runnable services will adopt the same logging setup as they are implemented.
