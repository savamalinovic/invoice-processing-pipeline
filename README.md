# Invoice Processing System

University Java project skeleton for an invoice processing system built as a Maven multi-module application.

Most service business logic has not been implemented yet. The current repository contains the initial module structure, minimal runnable entry points, the shared domain model, shared InvoiceEvent JSON contract, SHA-256 utility and TCP frame codecs in `common`, secure XML parsing in Parser, Parser TCP transport, Parser-side Redis duplicate registration, Parser-side RabbitMQ publisher, Watcher folder monitoring and TCP delivery, local validator business rules, Java RMI exposure for the Validator service, and a Parser-side RMI client.

RabbitMQ topology decisions are documented, but no MQ publisher or consumer has been implemented yet.

## Modules

| Module | Purpose |
| --- | --- |
| `common` | Shared invoice domain model, RMI contracts, RabbitMQ topology constants, InvoiceEvent JSON contract, SHA-256 helper, and tested TCP frame/ACK codecs. |
| `watcher-service` | Folder-monitoring workflow that buffers XML invoice files, sends stable files to Parser over TCP, and moves accepted files to processed storage. |
| `parser-service` | Secure XML parsing into the shared Invoice model, bounded TCP transport, Parser-side Validator RMI client, Redis duplicate registration store, RabbitMQ invoice-event publisher, and smoke-test utility; complete Parser processing workflow not implemented yet. |
| `validator-service` | Local invoice validation rules exposed through Java RMI. |
| `enrichment-service` | Enrichment service skeleton. |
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

The Parser module includes `org.unibl.etf.invoice.parser.tools.ValidatorRmiSmokeApplication` as a development smoke-test utility for calling the remote Validator. The full Parser workflow is not implemented yet.

Secure XML parsing maps XML invoices into the shared `Invoice` model. Business validation remains the responsibility of the Validator service.

The shared TCP invoice frame codec, acknowledgment codec, and SHA-256 raw-byte utility are implemented and tested.

Parser TCP transport exists and uses a bounded worker pool, but actual Parser invoice processing and `ParserApplication` startup are not connected yet.

Parser-side Redis duplicate registration is implemented as an isolated store, but it is not connected to the Parser TCP handler or `ParserApplication` yet. Deduplication keys use `invoice:dedup:{id}` by default, and registration uses one atomic Redis `SET key value NX` operation. Redis unavailability is treated as infrastructure failure, not as "invoice is new".

The shared `InvoiceEvent` JSON contract is implemented in `common`. Parser-side RabbitMQ publishing is implemented as an isolated publisher, but it is not connected to the Parser TCP workflow yet. Parser publishes only `invoices.validated` and `invoices.rejected` events to the `invoices.events` exchange. Messages are persistent UTF-8 JSON, mandatory routing is enabled, and publisher confirms are required before publication is considered successful. RabbitMQ password comes from `RABBITMQ_PASSWORD` or `-Drabbitmq.password=...`.

Optional real-Redis integration tests are skipped during normal builds. Run them only when a Redis server is available:

```bash
./mvnw -pl parser-service -Dredis.integration.tests=true test
```

Use `-Dredis.password=...` or the `REDIS_PASSWORD` environment variable when the test Redis server requires authentication.

Optional RabbitMQ integration tests are skipped during normal builds. Run them only when RabbitMQ is available:

```bash
./mvnw -pl parser-service -Drabbitmq.integration.tests=true test
```

Watcher folder monitoring is implemented. It watches the configured inbox, also performs initial and periodic reconciliation scans, waits for XML files to become stable, sends each stable file through the Parser TCP client, and moves only matching `ACCEPTED` files to the configured processed folder.

Rejected, oversized, unstable, unreadable, communication-failed, or move-failed files remain in the inbox and are retried by later reconciliation scans after the configured retry delay. Delivery is currently at least once: if Parser accepts a file but the local move fails, Watcher will retry it later. Future duplicate protection belongs in Redis/idempotency logic.

## RabbitMQ

The project messaging decision uses RabbitMQ through the native Java AMQP 0-9-1 client. The planned local broker settings are AMQP port `5672`, management UI port `15672`, and virtual host `/invoice-processing`.

RabbitMQ topology is designed in [docs/rabbitmq-topology.md](docs/rabbitmq-topology.md). No RabbitMQ publisher or consumer workflow has been implemented yet, and no broker password is stored in this repository.

## Logging

SLF4J and Logback are configured for implemented Watcher, Parser and Validator components. They log to the console and rolling service-specific files under `logs/` by default.

`LOG_DIR` overrides the log directory, and `LOG_LEVEL` overrides the default `INFO` production level. Future runnable services will adopt the same logging setup as they are implemented.
