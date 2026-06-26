# Invoice Processing System

University Java project skeleton for an invoice processing system built as a Maven multi-module application.

Most later-stage service business logic has not been implemented yet. The current repository contains the initial module structure, minimal runnable entry points, the shared domain model, shared InvoiceEvent JSON contract, SHA-256 utility and TCP frame codecs in `common`, the connected Parser invoice-processing workflow, Watcher folder monitoring and TCP delivery, local validator business rules, Java RMI exposure for the Validator service, a Parser-side RMI client, the connected Enrichment workflow, the backend Approval workflow, the Approval client, and Aggregator RabbitMQ ingestion into Redis state.

RabbitMQ topology decisions are documented. Parser publishing is implemented, Enrichment now consumes validated and retry-ready events, enriches invoices with BAM totals, and publishes enriched, retry or failed events with publisher confirms, Approval consumes enriched events and publishes approved or pending-approval events with publisher confirms, and Aggregator consumes lifecycle events into Redis.

## Modules

| Module | Purpose |
| --- | --- |
| `common` | Shared invoice domain model, RMI contracts, RabbitMQ topology constants, InvoiceEvent JSON contract, SHA-256 helper, and tested TCP frame/ACK codecs. |
| `watcher-service` | Folder-monitoring workflow that buffers XML invoice files, sends stable files to Parser over TCP, and moves accepted files to processed storage. |
| `parser-service` | Complete Parser workflow: TCP intake, SHA-256 check, secure XML parsing, Redis duplicate registration, Validator RMI call, and confirmed RabbitMQ publication. |
| `validator-service` | Local invoice validation rules exposed through Java RMI. |
| `enrichment-service` | Runnable enrichment workflow: consumes validated and retry-ready invoice events, calculates BAM totals using exchange rates, and publishes enriched, retry or failed events. |
| `approval-service` | Runnable backend Approval workflow: consumes enriched invoices and publishes automatic approvals or pending-approval events. |
| `approval-client` | JavaFX manual-approval client with a headless RabbitMQ backend for pending invoice decisions. |
| `aggregator-service` | Runnable lifecycle aggregator: consumes RabbitMQ invoice events, applies the deterministic reducer, persists Redis records, indexes and approved-client summaries, and sends best-effort UDP multicast notifications for new approvals. |
| `monitor-client` | JavaFX monitor client that receives approved-invoice UDP multicast notifications. |
| `rest-api-service` | Read-only Redis-backed REST API over Aggregator projections. |
| `invoice-generator` | Offline deterministic XML invoice generator for defense/demo datasets. |

## Prerequisites

- Java 21
- WSL

## Build

```bash
./mvnw clean verify
```

## Full Demo

The repeatable defense/demo toolset lives under `scripts/demo/` and writes runtime state under `.run/demo/{runId}`. It does not use Docker and does not persist RabbitMQ or Redis passwords.

Typical flow:

```bash
export RABBITMQ_PASSWORD='...'
scripts/demo/preflight.sh --with-guis
scripts/demo/build.sh
scripts/demo/start-backend.sh
scripts/demo/start-guis.sh
scripts/demo/generate.sh
scripts/demo/verify.sh --phase initial
# Use Approval Client to approve at least one pending invoice and reject one with a reason.
scripts/demo/verify.sh --phase final --allow-pending
scripts/demo/stop.sh
```

Backend modules launch with the Maven goal `exec:java`; JavaFX clients launch with `javafx:run`. See [docs/defense-runbook.md](docs/defense-runbook.md), [docs/end-to-end-verification.md](docs/end-to-end-verification.md), and [docs/demo-troubleshooting.md](docs/demo-troubleshooting.md) for the detailed runbook, verification rules, and recovery notes.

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

The Enrichment service owns and declares durable `q.enrichment.validated` and `q.enrichment.retry.ready` queues, consumes both with manual acknowledgments, and acknowledges a source delivery only after the required outgoing event has been confirmed by RabbitMQ. Prefetch and consumer count are externally configurable through `enrichment.properties`, bounding in-flight work at approximately `consumer count * prefetch`.

For successful enrichment, `totalBAM = originalTotal * rateToBam`; individual line totals are not rounded, and only the final BAM total is rounded with `RoundingMode.HALF_UP` using `enrichment.total.bam.scale` (default `2`). Each newly published event receives a fresh message ID; the invoice ID remains the business correlation identifier.

The Enrichment publisher supports `invoices.enriched`, `invoices.retry` and `invoices.failed` events. It publishes persistent UTF-8 JSON `InvoiceEvent` messages with mandatory routing and publisher confirms. It also declares Enrichment-owned delayed retry topology: `invoices.retry` enters `q.enrichment.retry.delay`, waits for the configured queue TTL, and is dead-lettered back to the exchange with `invoices.retry.ready` for Enrichment retry consumption. The default retry delay is 10 seconds.

Exchange-rate unavailability is represented with reason `RATE_UNAVAILABLE`. An initial `VALIDATED` failure publishes a `RETRY` event with retry count `1`; delayed `RETRY` failures increment the count until `enrichment.max.retry.count` (default `3`), then publish `FAILED` with the current count. Publisher failure requeues the source delivery, so Enrichment delivery is at least once and can produce duplicate downstream events if publication succeeded but the source acknowledgment was lost. Downstream Approval or Aggregator queues are still required for mandatory `invoices.enriched` and `invoices.failed` publication to succeed.

The Approval service owns and declares durable `q.approval.enriched`, consumes `invoices.enriched` events with manual acknowledgments, and trusts the `totalBam` and `rateSource` fields calculated by Enrichment. The automatic approval threshold is configured in `approval.properties` with `approval.auto.threshold.bam`, defaults to `100.00`, and is compared with `BigDecimal.compareTo`; invoices with `totalBam <= threshold` are published as `APPROVED` to `invoices.approved`, while larger invoices are published as `PENDING_APPROVAL` to `invoices.pending_approval`. Each Approval-created event receives a fresh message ID and preserves the source retry count.

Approval acknowledges the enriched source delivery only after the outgoing approved or pending-approval publication is persistent, confirmed by RabbitMQ and not returned by mandatory routing. Approval declares only its own input queue and the shared exchange; it does not declare Approval-client or Aggregator queues, so `invoices.pending_approval` and `invoices.approved` may be unroutable until downstream topology exists.

The Approval client provides a JavaFX GUI backed by the headless manual-review RabbitMQ backend. It owns durable queue `q.approval-client.pending`, bound to `invoices.pending_approval`, and consumes with manual acknowledgments and finite prefetch. Valid pending deliveries remain unacknowledged while awaiting a user decision exposed through asynchronous backend methods. Pending requests appear in real time, and the GUI displays invoice, client and item details needed for manual review. Manual approve publishes `invoices.approved` with reason `MANUAL_APPROVED`; manual reject publishes `invoices.rejected` with a required nonblank reason using `MANUAL_REJECTED: <reason>`. Approval and rejection operations are asynchronous and do not block the JavaFX Application Thread.

The original pending delivery is acknowledged only after the outgoing decision publication is confirmed and not returned by mandatory routing. If the client closes with unresolved requests, those unacknowledged deliveries return to RabbitMQ for redelivery.

Run the Approval client GUI with a graphical desktop available:

```bash
RABBITMQ_PASSWORD=... ./mvnw -pl approval-client javafx:run
```

Under WSL, WSLg or another working X11/Wayland display is required. Starting the Approval client declares `q.approval-client.pending`; Approval Service publication to `invoices.pending_approval` requires that queue or another matching sink topology to exist. Manual decision publication to `invoices.approved` or `invoices.rejected` is mandatory, so a downstream Aggregator queue or temporary sink binding must exist for those routing keys during manual smoke tests.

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

The Approval service has unit coverage in the normal build. Optional RabbitMQ integration tests, when enabled for local broker verification, are run with:

```bash
./mvnw -pl approval-service -Drabbitmq.integration.tests=true test
```

Approval-client unit coverage runs in the normal build. When RabbitMQ integration tests are added or enabled for local broker verification, use:

```bash
./mvnw -pl approval-client -Drabbitmq.integration.tests=true test
```

The Aggregator service owns durable queue `q.aggregator.events`, bound only to lifecycle routes `invoices.validated`, `invoices.rejected`, `invoices.enriched`, `invoices.retry`, `invoices.failed`, `invoices.pending_approval` and `invoices.approved`. It deliberately does not bind `invoices.retry.ready`, which is an Enrichment-internal transport route. The consumer uses one long-lived RabbitMQ connection, finite configurable prefetch, manual acknowledgments and up to `rabbitmq.consumer.count` consumer channels. Successful CREATED, UPDATED, DUPLICATE, STALE and NO_CHANGE repository outcomes are acknowledged; permanently invalid deliveries are rejected without requeue; temporary Redis or infrastructure failures are nacked with requeue.

Aggregated invoice records are stored as UTF-8 JSON at `invoice:{id}` by default, processed event markers use `invoice:event:{messageId}`, and lifecycle indexes are Redis sorted sets named `invoices` and `invoices:status:{STATUS}`. For newly approved invoices, Aggregator also maintains one Redis hash per client at `client:{jib}` with exactly these fields: `totalBAM`, `count`, `lastInvoiceId` and `lastUpdated`. `totalBAM` is stored with `BigDecimal.toPlainString()` and summary updates are atomic with the invoice record, event marker and indexes in the same Redis optimistic transaction. Only the first transition to `APPROVED` increments the client summary; duplicates, stale events, no-change events and `APPROVED` to `APPROVED` same-status updates do not change totals.

The reducer applies deterministic lifecycle transitions, treats `APPROVED`, `REJECTED` and `FAILED` as terminal statuses, marks stale processed events for idempotency, and updates record JSON plus indexes atomically through Redis optimistic transactions. Events for the same invoice or same client may be consumed concurrently across configured channels; Redis optimistic transactions and exact message-id idempotency protect state integrity without relying on RabbitMQ ordering.

After a new approval is committed to Redis, Aggregator sends a best-effort UDP multicast notification to `239.0.0.1:4446` by default. The shared JSON payload is:

```json
{"invoiceId":"INV-1","clientName":"Client Name","totalBAM":123.45,"status":"APPROVED","timestamp":"2026-06-23T10:15:30Z"}
```

UDP multicast has no delivery guarantee. Local serialization or send failures are logged and do not requeue the already-committed RabbitMQ event. The Monitor client can receive these notifications over multicast.

## Monitor Client

The Monitor client is a JavaFX GUI that joins UDP multicast group `239.0.0.1` on port `4446` and receives shared `ApprovedInvoiceNotification` JSON. It is multicast-only: it does not poll REST, read Redis, or access RabbitMQ.

Several Monitor instances may run at the same time on the same machine where the operating system supports multicast socket reuse. Each instance keeps its own bounded displayed history and local bounded exact-duplicate cache.

The table displays only fields present in the multicast notification: Invoice ID, Client name, Total BAM, Status, Notification timestamp, and Received timestamp. Exact duplicate suppression is local and includes the invoice/timestamp notification identity rather than only the invoice ID.

UDP multicast remains best effort and has no replay or reliability guarantee. Under WSL or constrained networks, multicast loopback/interface support may depend on the host networking setup. To bind a specific interface, use the optional override:

```bash
./mvnw -pl monitor-client javafx:run -Dmulticast.network.interface=lo
```

Launch the Monitor GUI with a graphical desktop available:

```bash
./mvnw -pl monitor-client javafx:run
```

Optional multicast integration tests are skipped during normal builds. Run them only when the local network stack supports multicast:

```bash
./mvnw -pl monitor-client -Dmulticast.integration.tests=true test
```

Optional Aggregator Redis integration tests are skipped during normal builds. Run them only when Redis is available:

```bash
./mvnw -pl aggregator-service -Dredis.integration.tests=true test
```

Optional Aggregator multicast integration tests are skipped during normal builds. Run them only when the local network stack supports multicast:

```bash
./mvnw -pl aggregator-service -Dmulticast.integration.tests=true test
```

## REST API Service

The REST API service is a read-only Jersey 3 application running on embedded Grizzly. It reads exclusively from the Aggregator-owned Redis projection: complete records from `invoice:{id}`, all invoice IDs from `invoices`, status indexes from `invoices:status:{STATUS}`, and client summaries from `client:{jib}`. It does not use RabbitMQ, multicast, another REST service, or in-memory copies as its source of truth.

Default address:

```bash
http://127.0.0.1:8080/api/
```

Launch:

```bash
REDIS_PASSWORD=... ./mvnw -pl rest-api-service exec
```

Endpoints:

- `GET /api/invoices` returns all complete aggregate records, newest first.
- `GET /api/invoices?status=approved|rejected|failed|pending` filters by public status. `pending` maps to internal `PENDING_APPROVAL`; retry-ready states are not public.
- `GET /api/invoices/{id}` returns one complete aggregate record or JSON `404`.
- `GET /api/clients/{jib}/summary` returns an approved-client summary for a 13-digit JIB or JSON `404`.
- `GET /api/stats` returns `totalInvoices`, exact `totalBAM`, `averageBAM`, and `pendingCount`.

`averageBAM` is calculated over records whose BAM amount is known and positive; records without `totalBam` are excluded from the average denominator. API errors are JSON and do not expose stack traces or credentials.

Optional REST Redis tests are skipped during normal builds. Run them only when Redis is available:

```bash
./mvnw -pl rest-api-service -Dredis.integration.tests=true test
```

## Invoice Generator

The `invoice-generator` module creates a deterministic XML dataset for the Watcher inbox without starting or contacting Watcher, Parser, RabbitMQ, Redis, REST or the exchange-rate API. It writes complete files to a staging directory first, then publishes them into the output directory with atomic moves where the filesystem supports them.

Defaults in `invoice-generator.properties` generate 100 unique invoice IDs plus 5 duplicate-ID files and 2 malformed XML files, for 107 files total. The unique invoices are distributed as 55 expected automatic approvals, 25 expected manual-approval cases and 20 Validator-invalid cases. Duplicate and malformed files are extra fixtures and do not count toward the 100 unique invoices.

The default output directory is the Watcher default inbox, `/invoices/inbox`. The default staging directory is `/invoices/generator-staging`, and the default manifest is `/invoices/generated-invoices-manifest.csv`. All generator properties can be overridden with identical-name system properties, so local smoke runs should normally target temporary directories:

```bash
./mvnw -pl invoice-generator exec \
  -Dgenerator.output.directory=/tmp/invoices/inbox \
  -Dgenerator.staging.directory=/tmp/invoices/generator-staging \
  -Dgenerator.manifest.path=/tmp/invoices/generated-invoices-manifest.csv
```

The default seed is `202605`. With the same seed, clock date and configuration, the generator produces the same invoice IDs, file order, scenario order, client data, amounts, currencies, dates and manifest rows. The generator uses exact `BigDecimal` arithmetic for money and writes only the Parser input XML fields: `id`, `client`, `date`, `currency` and `items`.

Release modes are `BURST` and `PACED`. `BURST` stages the whole dataset first and then releases files sequentially as fast as possible. `PACED` releases sequentially with `generator.release.delay.ms` between files. The manifest CSV contains one row per generated file with `sequence`, `fileName`, `invoiceId`, `scenario`, `uniqueInvoice`, `duplicateOf`, `expectedParserResult`, `expectedValidatorResult`, `expectedApprovalPath`, `currency`, `sourceTotal` and `notes`, plus commented summary rows.

By default `generator.overwrite=false`, so any existing planned output XML file or manifest causes a preflight failure before publication. With overwrite enabled, only exact filenames in the current generation plan are replaced; unrelated inbox files are left alone.

Optional compatibility tests instantiate the real Parser XML parser and Validator implementation without starting network services:

```bash
./mvnw -pl invoice-generator -Dgenerator.compatibility.tests=true test
```

Watcher folder monitoring is implemented. It watches the configured inbox, also performs initial and periodic reconciliation scans, waits for XML files to become stable, sends each stable file through the Parser TCP client, and moves only matching `ACCEPTED` files to the configured processed folder.

Rejected, oversized, unstable, unreadable, communication-failed, or move-failed files remain in the inbox and are retried by later reconciliation scans after the configured retry delay. Delivery is currently at least once: if Parser accepts a file but the local move fails, Watcher will retry it later. Future duplicate protection belongs in Redis/idempotency logic.

## RabbitMQ

The project messaging decision uses RabbitMQ through the native Java AMQP 0-9-1 client. The planned local broker settings are AMQP port `5672`, management UI port `15672`, and virtual host `/invoice-processing`.

RabbitMQ topology is designed in [docs/rabbitmq-topology.md](docs/rabbitmq-topology.md). Parser publishing, the Enrichment validated/retry-ready consumers plus event publisher, the Approval enriched consumer plus event publisher, Approval-client pending consumption and manual decision publishing, and Aggregator lifecycle consumption are implemented; no broker password is stored in this repository.

## Logging

SLF4J and Logback are configured for implemented Watcher, Parser, Validator, Enrichment, Approval, Approval-client and Aggregator components. They log to the console and rolling service-specific files under `logs/` by default.

`LOG_DIR` overrides the log directory, and `LOG_LEVEL` overrides the default `INFO` production level. Future runnable services will adopt the same logging setup as they are implemented.
