# Defense Runbook

This runbook launches one isolated demo run under `.run/demo/{runId}`. It does not start Redis or RabbitMQ and never stores passwords in `run.env`.

## Prerequisites

- Java 21.
- Python 3.
- Redis reachable on the configured host and port.
- RabbitMQ reachable on the configured host and port, with virtual host `/invoice-processing` unless overridden.
- JavaFX display support for the Approval Client and Monitor. On WSL, use WSLg or a working X11 server.

## Environment

```bash
export RABBITMQ_PASSWORD='your-broker-password'
# Optional when Redis requires authentication:
export REDIS_PASSWORD='your-redis-password'
# Optional stable run name:
export DEMO_RUN_ID='defense-20260624'
# Optional demo Redis database, default is 15:
export DEMO_REDIS_DATABASE='15'
```

Do not put passwords in `scripts/demo/config.env.example` or `.run/demo/*/run.env`.

## Build

```bash
scripts/demo/build.sh
```

This runs `./mvnw clean verify`, `./mvnw install -DskipTests`, then `git diff --check`.

## Preflight

```bash
scripts/demo/preflight.sh --with-guis
```

The script checks Java, Python, the Maven wrapper, Redis TCP reachability, RabbitMQ authentication and vhost access, required ports, run-directory writability, and graphical environment availability.

## Start Backend

```bash
scripts/demo/start-backend.sh
```

Startup order is downstream first:

1. Aggregator
2. REST API
3. Approval Service
4. Enrichment Service
5. Validator Service
6. Parser Service
7. Watcher Service

The backend uses run-specific Watcher inbox and processed folders, the selected Redis database, the selected RabbitMQ vhost, and per-service logs under `.run/demo/{runId}/logs`.

## Start GUIs

```bash
scripts/demo/start-guis.sh
```

Start the Approval Client before generation so `q.approval-client.pending` exists. Start Monitor before generation because UDP multicast has no replay.

To start a second Monitor instance for the optional multicast observation:

```bash
./mvnw -pl monitor-client javafx:run \
  -Dmulticast.group="$(. .run/demo/$(cat .run/demo/current-run)/run.env; printf '%s' "$MULTICAST_GROUP")" \
  -Dmulticast.port="$(. .run/demo/$(cat .run/demo/current-run)/run.env; printf '%s' "$MULTICAST_PORT")"
```

## Readiness And Status

```bash
scripts/demo/status.sh
```

This prints the run ID, Redis database, REST URL, service PIDs, log paths, XML counts, manifest counts when present, REST run counts when reachable, and RabbitMQ queue metrics when `rabbitmqctl` is installed.

## Generate Invoices

```bash
scripts/demo/generate.sh
```

Default release mode is `BURST`. To pace file publication:

```bash
scripts/demo/generate.sh --paced 250
```

Use `--without-guis` only for a limited headless pipeline test. Pending messages will not be manually actionable without the Approval Client, and approved multicast messages may be missed without Monitor.

## Initial Verification

```bash
scripts/demo/verify.sh --phase initial --json-report ".run/demo/$(cat .run/demo/current-run)/initial-report.json"
```

Expected default manifest counts:

- 107 generated files.
- 100 `uniqueInvoice=true` rows.
- 5 duplicate-ID fixtures.
- 2 malformed XML fixtures.

Foreign-currency invoices may be `APPROVED`, `PENDING_APPROVAL`, `RETRY`, or `FAILED` unless strict FX verification is requested:

```bash
scripts/demo/verify.sh --phase initial --strict-fx
```

## Manual Approval Actions

In the Approval Client:

1. Select a pending invoice.
2. Inspect invoice, client, and item details.
3. Approve at least one pending invoice.
4. Select another pending invoice.
5. Enter a nonblank rejection reason.
6. Reject that invoice.
7. Observe each request is removed only after confirmed publication.
8. Observe newly approved invoices in Monitor.
9. Confirm rejected invoices do not create approved Monitor rows.

To complete the full demo, process every pending invoice. For a shorter defense, leave some pending and use partial final verification.

## Final Verification

Complete mode requires zero run-specific pending approvals:

```bash
scripts/demo/verify.sh --phase final
```

Partial mode permits remaining pending invoices but still requires at least one manual approval and one manual rejection:

```bash
scripts/demo/verify.sh --phase final --allow-pending
```

Final verification checks manual outcomes only within the manifest’s pending-intended invoice set. Validator rejections are not counted as manual rejections.

## REST Examples

Load the active run settings:

```bash
RUN_ID="$(cat .run/demo/current-run)"
. ".run/demo/${RUN_ID}/run.env"
```

List run invoices:

```bash
curl -s "${REST_BASE_URL%/}/invoices" | python3 -m json.tool
```

Get a real invoice ID from the manifest:

```bash
INVOICE_ID="$(MANIFEST_PATH="$MANIFEST_PATH" python3 - <<'PY'
import csv, os
manifest = os.environ["MANIFEST_PATH"]
with open(manifest, newline="", encoding="utf-8") as handle:
    rows = (line for line in handle if not line.startswith("#"))
    for row in csv.DictReader(rows):
        if row["uniqueInvoice"].lower() == "true":
            print(row["invoiceId"])
            break
PY
)"
curl -s "${REST_BASE_URL%/}/invoices/${INVOICE_ID}" | python3 -m json.tool
```

Get a real JIB from REST output:

```bash
JIB="$(curl -s "${REST_BASE_URL%/}/invoices" | python3 -c 'import json,sys; rows=json.load(sys.stdin); print(next(r["invoice"]["client"]["jib"] for r in rows if r.get("status")=="APPROVED"))')"
curl -s "${REST_BASE_URL%/}/clients/${JIB}/summary" | python3 -m json.tool
```

## Supplementary Checks

Redis checks must use exact known keys only:

```bash
redis-cli -n "$DEMO_REDIS_DATABASE" GET "invoice:${INVOICE_ID}"
redis-cli -n "$DEMO_REDIS_DATABASE" HGETALL "client:${JIB}"
redis-cli -n "$DEMO_REDIS_DATABASE" ZSCORE invoices "$INVOICE_ID"
```

RabbitMQ queue metrics:

```bash
rabbitmqctl -p "$DEMO_RABBITMQ_VHOST" list_queues name messages_ready messages_unacknowledged consumers
```

Do not purge queues or flush Redis during normal demo recovery.

## Logs

Follow all service logs:

```bash
scripts/demo/logs.sh
```

Ctrl+C stops only the log follower.

## Shutdown

```bash
scripts/demo/stop.sh
```

Shutdown signals only PID-owned Maven processes from the active run. Logs, PIDs removed during stop, manifests, and generated files remain under `.run/demo/{runId}`.

## Failed Run Recovery

1. Check `scripts/demo/status.sh`.
2. Inspect `.run/demo/{runId}/logs`.
3. Run `scripts/demo/stop.sh`.
4. Start a new run by setting a new `DEMO_RUN_ID`, or keep the same run and use `scripts/demo/generate.sh --overwrite` only when you intentionally want to regenerate the same manifest and XML filenames.
