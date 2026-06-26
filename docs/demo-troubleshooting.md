# Demo Troubleshooting

## Missing `RABBITMQ_PASSWORD`

Set the password in the shell before running preflight or startup:

```bash
export RABBITMQ_PASSWORD='...'
```

The scripts never write this value to `run.env`, PID files, or logs.

## Redis Connection Failure

Confirm Redis is running and reachable:

```bash
redis-cli -n 15 PING
```

Use the selected `DEMO_REDIS_DATABASE`. Do not use `KEYS`, `SCAN`, or flush commands as a first recovery step.

## RabbitMQ `ACCESS_REFUSED`

Check the username, password, and vhost:

```bash
rabbitmqctl list_vhosts
rabbitmqctl -p /invoice-processing list_permissions
```

The demo scripts do not create users or grant permissions.

## RabbitMQ `PRECONDITION_FAILED`

This usually means an existing durable queue has incompatible declaration arguments, often the retry delay queue TTL. Do not let scripts delete shared queues automatically. Stop services, inspect queue arguments, and remove only an empty known demo queue manually when you are sure it is safe.

## Common Artifact Not Installed

Run:

```bash
scripts/demo/build.sh
```

The script performs a full verification and then installs reactor artifacts with skipped tests for launch commands.

## JavaFX No Display

`start-guis.sh` requires `DISPLAY` or `WAYLAND_DISPLAY`. Under WSL, use WSLg or configure X11 forwarding before launching JavaFX.

## Multicast Interface Issues

If Monitor starts but receives nothing, try binding a known interface:

```bash
export MULTICAST_NETWORK_INTERFACE='lo'
scripts/demo/start-backend.sh
scripts/demo/start-guis.sh
```

Monitor must start before approvals occur because multicast has no replay.

## REST Port 8080 Occupied

Set another port before preflight/startup:

```bash
export REST_PORT='18080'
scripts/demo/preflight.sh
```

## Parser TCP Port Occupied

Set another parser port:

```bash
export PARSER_PORT='15000'
scripts/demo/preflight.sh
```

Watcher and Parser receive the same override.

## Validator RMI Port Occupied

Set another RMI port:

```bash
export RMI_PORT='11099'
scripts/demo/preflight.sh
```

Validator and Parser receive matching RMI overrides.

## No Pending Invoices In Approval GUI

Check that the Approval Client started before generation and that `q.approval-client.pending` exists. Also verify the generator produced pending-intended manifest rows:

```bash
RUN_ID="$(cat .run/demo/current-run)"
. ".run/demo/${RUN_ID}/run.env"
MANIFEST_PATH="$MANIFEST_PATH" python3 - <<'PY'
import csv
import os
with open(os.environ["MANIFEST_PATH"], newline="", encoding="utf-8") as handle:
    rows = [row for row in csv.DictReader(line for line in handle if not line.startswith("#"))
            if row["expectedApprovalPath"] == "PENDING_APPROVAL"]
print(len(rows))
PY
```

Use `scripts/demo/status.sh` and the Approval Client log first; do not purge queues.

## Monitor Receives Nothing

Monitor must be running before automatic or manual approvals. If it starts after approval, use REST to prove the reliable state and approve another pending invoice to create a new best-effort multicast observation.

## Foreign Invoices Stuck In `RETRY`

Foreign-currency enrichment depends on exchange-rate availability or Redis cache contents. Initial verification accepts `APPROVED`, `PENDING_APPROVAL`, `RETRY`, and `FAILED` unless `--strict-fx` is used.

## Generator Collision With `overwrite=false`

The generator refuses to overwrite planned XML files or an existing manifest. Use a new `DEMO_RUN_ID` for a fresh run, or `scripts/demo/generate.sh --overwrite` only when intentionally regenerating the same run.

## Stale PID File

Startup and stop scripts detect stale PID files and remove them when the recorded process is gone. If a live PID does not match the expected Maven module, the scripts refuse to signal it.

## Structurally Parseable Malformed Fixture

One malformed fixture may still be structurally parseable by a generic XML parser. The manifest’s `uniqueInvoice` and `scenario` fields remain authoritative; verification does not infer uniqueness by parsing XML.

## Why Manifest `uniqueInvoice` Is Authoritative

The generator manifest describes fixture intent: unique invoices, duplicate-ID files, and malformed files. REST verification compares only the unique business invoice IDs from the manifest, so duplicate and malformed fixtures cannot distort the expected counts.
