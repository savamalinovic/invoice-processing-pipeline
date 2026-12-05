# Manual startup

Run these commands from the repository root. Each service runs in its own terminal. For scripted startup and manifest-based verification, use the [demo runbook](demo-runbook.md).

## Prerequisites

Install JDK 21, Redis, and RabbitMQ. Use a graphical session for the Approval Client and Monitor. On WSL, use WSLg or an X11 display. The REST examples use `curl` and Python 3 to format JSON. Enrichment needs a usable cached rate or access to its rate API, including for the BAM examples.

On Linux or WSL installations that use `service`, start the infrastructure:

```bash
sudo service redis-server start
sudo service rabbitmq-server start
sudo rabbitmqctl status
```

These commands use the default local Redis and RabbitMQ addresses, `127.0.0.1:6379` and `127.0.0.1:5672`. The manual setup uses Redis database `0`. To use a different database, pass the same `-Dredis.database=<number>` to Aggregator, REST API, Enrichment, and Parser.

## Configure RabbitMQ and build

On a fresh broker, create the application vhost and user once. Enter the password when `rabbitmqctl add_user` prompts for it.

```bash
sudo rabbitmqctl add_vhost /invoice-processing
sudo rabbitmqctl add_user invoice_app
sudo rabbitmqctl set_permissions -p /invoice-processing invoice_app '.*' '.*' '.*'
```

If the vhost and user already exist, use their configured credentials. Run `sudo rabbitmqctl list_user_permissions invoice_app` to check access to `/invoice-processing`.

```bash
./mvnw clean verify
./mvnw install -DskipTests
mkdir -p runtime/inbox runtime/processed runtime/staging
```

## Start the services

Open one terminal per application and wait for startup before proceeding to the next row. In the terminals for Aggregator, Approval Client, Approval Service, Enrichment, and Parser, load the broker password with a hidden prompt:

```bash
read -rsp 'RabbitMQ password: ' RABBITMQ_PASSWORD
printf '\n'
export RABBITMQ_PASSWORD
```

If Redis requires authentication, use the same pattern for `REDIS_PASSWORD` in the Aggregator, REST API, Enrichment, and Parser terminals.

| Order | Application | Command |
| --- | --- | --- |
| 1 | Aggregator | `./mvnw -pl aggregator-service exec:java` |
| 2 | REST API | `./mvnw -pl rest-api-service exec:java` |
| 3 | Approval Client | `./mvnw -pl approval-client javafx:run` |
| 4 | Monitor | `./mvnw -pl monitor-client javafx:run` |
| 5 | Approval Service | `./mvnw -pl approval-service exec:java` |
| 6 | Enrichment | `./mvnw -pl enrichment-service exec:java` |
| 7 | Validator | `./mvnw -pl validator-service exec:java` |
| 8 | Parser | `./mvnw -pl parser-service exec:java` |
| 9 | Watcher | Run the command below. |

```bash
./mvnw -pl watcher-service exec:java \
  -Dwatcher.inbox.path="$PWD/runtime/inbox" \
  -Dwatcher.processed.path="$PWD/runtime/processed"
```

Validator's RMI registry listens on port `1099`, Parser accepts TCP transfers on `127.0.0.1:5000`, and REST is available at `http://127.0.0.1:8080/api/`. Approval Client declares the manual review queue during startup. Monitor listens for new approval notifications on multicast group `239.0.0.1`, port `4446`. Both multicast clients use the operating system's default interface unless configured. If Monitor cannot join, see [multicast troubleshooting](demo-troubleshooting.md#multicast-interface-issues).

## Submit an invoice

Paste the function into a separate Bash terminal. It writes the XML under `runtime/staging`, then moves the completed file into the Watcher inbox. Keep both directories on the same filesystem.

```bash
submit_invoice() {
  local unit_price="$1"
  INVOICE_ID="INV-MANUAL-$(date +%s%N)"
  local file="invoice-${INVOICE_ID}.xml"

  cat > "runtime/staging/$file" <<EOF_XML || return
<?xml version="1.0" encoding="UTF-8"?>
<invoice>
  <id>${INVOICE_ID}</id>
  <client>
    <name>Example Client</name>
    <jib>1234567891012</jib>
    <email>client@example.com</email>
  </client>
  <date>$(date +%F)</date>
  <currency>BAM</currency>
  <items>
    <item>
      <description>Consulting</description>
      <quantity>2</quantity>
      <unitPrice>${unit_price}</unitPrice>
    </item>
  </items>
</invoice>
EOF_XML
  mv -- "runtime/staging/$file" "runtime/inbox/$file"
}

submit_invoice 25.00
```

With the default threshold, the 50.00 BAM invoice is approved automatically. When the first invoice has been processed, query its status from the same terminal:

```bash
curl -fsS "http://127.0.0.1:8080/api/invoices/${INVOICE_ID}" | python3 -m json.tool
curl -fsS http://127.0.0.1:8080/api/stats | python3 -m json.tool
```

Run `submit_invoice 75.00` for a fresh 150.00 BAM invoice. It reaches `PENDING_APPROVAL`. Approve it in Approval Client or reject it with a nonblank reason, then query the new `INVOICE_ID` using the same REST command. Monitor may display new approvals. Use REST to verify the state.

## Generate a batch

With all services running, use the generator's default fixture counts and give each run fresh paths and invoice IDs:

```bash
RUN_TAG="$(date +%Y%m%d-%H%M%S)"
./mvnw -pl invoice-generator exec:java \
  -Dgenerator.output.directory="$PWD/runtime/inbox" \
  -Dgenerator.staging.directory="$PWD/runtime/generator-staging/${RUN_TAG}" \
  -Dgenerator.manifest.path="$PWD/runtime/manifest-${RUN_TAG}.csv" \
  -Dgenerator.file.prefix="invoice-${RUN_TAG}-" \
  -Dgenerator.invoice.id.prefix="INV-${RUN_TAG}-"
```

The default manifest contains 100 unique invoices, five duplicate-ID fixtures, and two parser-negative XML fixtures. Watcher moves TCP-accepted files to `runtime/processed`. Parser-negative files remain in the inbox for reconciliation. For checks scoped to one generated run, follow the [demo runbook](demo-runbook.md).

## Stop the services

Press Ctrl+C in each service terminal, starting with Watcher and working back up the startup table. Stop Redis and RabbitMQ separately if they were started for this run and no other application is using them.
