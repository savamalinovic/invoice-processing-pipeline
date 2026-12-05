# Invoice Processing Pipeline

A distributed Java 21 backend that takes XML invoices from a watched folder, validates them, converts amounts to BAM, and routes them to automatic or manual approval. RabbitMQ carries lifecycle events, and a read-only REST API serves invoice status and client summaries from Redis.

```mermaid
flowchart LR
    XML[XML file] --> Watcher
    Watcher -->|TCP frame + SHA-256| Parser
    Parser <-->|Java RMI| Validator
    Parser -->|RabbitMQ · validated| Enrichment
    Enrichment -->|RabbitMQ · enriched| Approval
    Approval -->|RabbitMQ · pending| Review[Approval Client]
    Parser -->|RabbitMQ · lifecycle events| Aggregator
    Enrichment -->|RabbitMQ · lifecycle events| Aggregator
    Approval -->|RabbitMQ · lifecycle events| Aggregator
    Review -->|RabbitMQ · manual decision| Aggregator
    Aggregator -->|writes projections| Redis
    Redis -->|read-only queries| REST[REST API]
    Aggregator -.->|UDP multicast · approvals| Monitor
```

## Reliability decisions

1. **Deduplicate files and events at different boundaries.** Parser reserves the canonical invoice ID with a single Redis `SET ... NX`. A duplicate receives TCP `ACCEPTED` without a second validation or publication. Aggregator tracks the exact RabbitMQ message ID and applies invoice, index, and approved-client summary changes atomically. Duplicate, stale, and no-change events leave client totals untouched and emit no UDP notification.
2. **Delay exchange-rate retries at the broker.** If Enrichment cannot obtain a usable rate, it publishes `RETRY` with count 1 and reason `RATE_UNAVAILABLE`. RabbitMQ holds it in a TTL queue for 10 seconds by default, then dead-letters it to the retry-ready route. The default permits three delayed attempts after the initial failure. Failure on attempt 3 produces `FAILED` with retry count 3.
3. **Acknowledge after the required handoff.** For a newly processed invoice, Parser returns TCP `ACCEPTED` after RabbitMQ confirms the validated or validation-rejected event and mandatory routing reports no return. TCP `ACCEPTED` lets Watcher archive the file. The business outcome appears separately in REST. Enrichment, Approval, and Approval Client acknowledge source deliveries after the outgoing publication passes the same checks. Enrichment and Approval requeue the source if publishing fails. Approval Client keeps the delivery unacknowledged during review and returns it to pending in the UI if publishing fails. Aggregator acknowledges valid lifecycle events after applying or recognizing them in Redis, which holds the authoritative state for REST. Approval notifications are sent by best-effort UDP multicast after the Redis commit. Monitor can miss them and has no replay.

## Quick start

Run from the repository root with JDK 21, Bash, Python 3.10+, and a graphical session for both JavaFX clients (WSLg or X11 on WSL). Start RabbitMQ on `127.0.0.1:5672` with an `invoice_app` user that has configure, write, and read permissions on `/invoice-processing`. Start Redis on `127.0.0.1:6379` with database 15 available. Enrichment requires a reachable rate API or a usable cached rate, including for BAM. See the [runbook](docs/demo-runbook.md) and [RabbitMQ topology](docs/rabbitmq-topology.md).

```bash
read -rsp 'RabbitMQ password: ' RABBITMQ_PASSWORD
printf '\n'
export RABBITMQ_PASSWORD
# If Redis requires authentication, set REDIS_PASSWORD in the shell as well.
export DEMO_RUN_ID="demo-$(date +%Y%m%d-%H%M%S)"
scripts/demo/build.sh
scripts/demo/run-all.sh
scripts/demo/verify-initial.sh
```

The scripts build with `./mvnw clean verify`, install the Maven modules, start downstream services first, and launch both GUIs before generating invoices. Logs and the manifest are under `.run/demo/$DEMO_RUN_ID/`.

```bash
curl -fsS http://127.0.0.1:8080/api/stats
```

Example response after initial verification of the default dataset in a fresh Redis database:

```json
{"totalInvoices":100,"totalBAM":312778.18,"averageBAM":3909.73,"pendingCount":25}
```

`/api/stats` covers the selected Redis database. BAM totals can vary with exchange rates. The demo verifier checks the invoice IDs in the current run's manifest.

| Input | Watcher and Parser | REST outcome |
| --- | --- | --- |
| Valid 100.00 BAM invoice | TCP `ACCEPTED`, file moved to processed | `APPROVED` at the inclusive default threshold |
| Duplicate of that invoice | TCP `ACCEPTED`, duplicate file moved to processed | The original invoice remains the single record for that ID |
| Malformed invoice XML | TCP `REJECTED`, file stays in the inbox for Watcher reconciliation | No invoice record |

The generator uses a configurable seed (default `202605`). It releases **107 files** by default. The manifest marks **100 unique invoices** (`uniqueInvoice=true`), plus **5 duplicate-ID fixtures** and **2 parser-negative XML fixtures**. Among the unique invoices, 55 are intended for automatic approval, 25 for manual review, and 20 for Validator rejection. Foreign-currency invoices can reach `RETRY` or `FAILED` if rates are unavailable.

In Approval Client, approve one pending invoice and reject another with a nonblank reason. Then run:

```bash
scripts/demo/verify-final.sh --allow-pending
scripts/demo/stop.sh
```

Omit `--allow-pending` after reviewing every pending invoice. To run each service in its own terminal and submit a single invoice, follow the [manual startup guide](docs/manual-startup.md). For the verifier's exact checks and recovery steps, see [end-to-end verification](docs/end-to-end-verification.md) and [demo troubleshooting](docs/demo-troubleshooting.md).

## Demo screenshots

Approval Client shows a **100.01 BAM** invoice awaiting manual review.

![Approval Client with invoice INV-DEMO-demo-ui-000056 selected in PENDING_APPROVAL](docs/screenshots/approval-client.png)

Monitor receives the approval notification for the same invoice after Aggregator commits the new status to Redis.

![Monitor showing the approval notification for invoice INV-DEMO-demo-ui-000056](docs/screenshots/monitor-client.png)

## Tests and architecture

- `./mvnw clean verify` runs the standard headless test suite. Live Redis, RabbitMQ, multicast, and the full GUI demo are opt-in.
- Read the [architecture decisions](docs/architecture-decisions.md), [RabbitMQ topology](docs/rabbitmq-topology.md), and [logging guide](docs/logging.md) for implementation details.
