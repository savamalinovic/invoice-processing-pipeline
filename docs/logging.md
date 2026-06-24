# Logging

The project uses SLF4J as the logging API and Logback as the runtime logging provider.

## Output

Implemented runnable services log to the console and to their own rolling file:

- Parser: `${LOG_DIR:-logs}/parser-service.log`
- Validator: `${LOG_DIR:-logs}/validator-service.log`
- Enrichment: `${LOG_DIR:-logs}/enrichment-service.log`
- Approval: `${LOG_DIR:-logs}/approval-service.log`
- Approval client: `${LOG_DIR:-logs}/approval-client.log`
- Aggregator: `${LOG_DIR:-logs}/aggregator-service.log`
- Monitor client: `${LOG_DIR:-logs}/monitor-client.log`
- REST API: `${LOG_DIR:-logs}/rest-api-service.log`
- Invoice Generator: `${LOG_DIR:-logs}/invoice-generator.log`

Rolling files use UTF-8, UTC timestamps, daily rollover, a 10 MB file size trigger, 14 days of retention and a 250 MB total archive cap. The default log directory is `logs/`; set `LOG_DIR` to override it. Set `LOG_LEVEL` to override the default production root level of `INFO`.

Tests use `logback-test.xml`, log only to the console, default to `WARN`, and never create production log files. Set `TEST_LOG_LEVEL` to override the test level.

## Levels

- DEBUG: detailed diagnostics such as remote lookup attempts and per-connection frame flow.
- INFO: normal service state transitions and completed business operations.
- WARN: recoverable problems such as malformed client input, timeouts and expected rejection paths.
- ERROR: infrastructure failures and unexpected exceptions, always with the exception object.

## Context

Logs should include contextual fields when available:

- `filename`
- `invoiceId`
- `event`
- `status`
- `retryCount`

Parser processing uses these event names for major state transitions:

- `PROCESSING_STARTED`
- `INTEGRITY_VERIFIED`
- `XML_PARSED`
- `DUPLICATE_DETECTED`
- `VALIDATION_COMPLETED`
- `PUBLICATION_CONFIRMED`
- `PROCESSING_COMPLETED`
- `COMPENSATING_CLEANUP`

Enrichment logs startup, topology declaration, consumer registration, enrichment processing start, original total calculation, rate source selection, final BAM total calculation, confirmed `ENRICHED`/`RETRY`/`FAILED` publication, successful acknowledgment, malformed or incompatible deliveries, handler requeue decisions, stale retry-field cleanup, maximum retry exhaustion, and shutdown cleanup. Logs include `messageId`, `invoiceId`, `routingKey`, `status`, `retryCount` or `consumerTag` when available, without logging complete JSON or full invoice objects.

Approval logs startup, topology declaration, consumer registration, enriched invoice receipt, approval decision, confirmed `APPROVED`/`PENDING_APPROVAL` publication, source acknowledgment, malformed or incompatible deliveries, handler requeue decisions, mandatory returns and shutdown cleanup. Logs include `messageId`, `invoiceId`, `routingKey`, `status`, `retryCount` or `consumerTag` when available, without logging complete JSON, client email addresses, item lists or full invoice objects.

Approval client logs JavaFX application startup, backend startup requests, backend connection success or failure, initial snapshot loading, listener dispatch, pending-list reconciliation, approve/reject submission, decision completion, uncertain settlement warnings and shutdown cleanup. Logs include `requestId`, `invoiceId`, `status`, `retryCount` or pending counts when available, without logging full invoices, item lists, client email addresses, complete rejection reasons, passwords or broker credentials.

Aggregator logs RabbitMQ startup, connection establishment, queue and binding declaration, consumer registration, delivery validation failures, repository processing, ACK/NACK/REJECT operations, Redis repository initialization and closure, created and updated invoice state, approved client summary creation or update, duplicate event markers, stale lifecycle events, no-change events, transaction retries, version changes, index updates, UDP multicast sender startup/shutdown, approved notification send attempts and shutdown cleanup. Logs include `messageId`, `invoiceId`, `routingKey`, `status`, `retryCount`, `consumerTag`, notification byte length or retry attempt when available, without logging full invoices, validation-error contents, complete notification JSON, JSON records, client email addresses, item details, passwords or Redis/RabbitMQ credentials.

Monitor client logs JavaFX startup, configuration loading, receiver startup, socket binding, multicast group joins, receiver thread startup, valid approved notification receipt, malformed datagrams, duplicate suppression, table trimming, receiver failures and shutdown cleanup. Logs include `invoiceId`, `status`, `totalBAM`, datagram byte length, source address or multicast endpoint when available, without logging complete notification JSON, full invoices, client email addresses, JIB values, passwords or credentials.

REST API logs startup, Redis query repository initialization, HTTP binding, safe access records, invoice list counts, invoice lookup outcomes, statistics calculation and shutdown. It logs route categories instead of raw JIB paths, and never logs complete invoice JSON, Redis passwords, client email addresses or stack traces in API responses.

Invoice Generator logs configuration loading, generation start, scenario-count summaries, staging completion, publication start and completion, manifest publication and final results. Per-file generation and release details are DEBUG only. It logs target collisions, XML generation failures, manifest failures and partial publication at ERROR, without logging complete XML, full invoices, client email addresses or item lists.

Use parameterized logging instead of string concatenation:

```java
logger.info("invoiceId={} event={}", invoiceId, event);
```

## Sensitive Data

Never log passwords, broker credentials, complete XML content, full hash bytes, full invoice objects, client email addresses or complete invoice item lists. Log identifiers and counts instead.

## Exception Boundaries

Log exceptions at the boundary that handles or terminates the operation. Avoid logging the same exception repeatedly through every layer. After logging an exception, either handle it completely at that boundary or rethrow it so the caller can decide how to proceed.

## Future Services

Each future runnable service must get its own `logback.xml` when its implementation begins. Empty skeleton modules do not receive service logging dependencies yet.
