# Architecture Decisions

## Current Decisions

- Use Java 21 and a Maven multi-module architecture.
- Do not use Docker.
- Jackson `2.19.2` is used for shared JSON serialization.
- All MQ stages use the shared `InvoiceEvent` envelope.
- `LocalDate` values and monetary `BigDecimal` values are preserved by the shared JSON codec.
- Redis will use port `6379`.
- Jedis `7.5.2` is the Redis Java client.
- Parser owns one bounded, long-lived Redis connection pool for duplicate registration.
- Parser worker threads borrow one Redis connection per deduplication operation and return it immediately.
- Redis duplicate key format is `invoice:dedup:{id}`.
- Parser duplicate registration uses one atomic Redis `SET key value NX` operation.
- Parser does not use `EXISTS` followed by `SET` for deduplication because that split check-and-write can race between concurrent workers.
- Successful and business-rejected invoices retain their Redis deduplication key.
- Future infrastructure failures before durable RabbitMQ publication will remove the deduplication key so the invoice can be retried.
- Redis unavailability is an infrastructure failure, not a "new invoice" result.
- Redis deduplication keys have no expiration in the current design.
- Redis duplicate registration provides idempotent duplicate protection but not a distributed exactly-once transaction.
- RabbitMQ uses the native Java AMQP 0-9-1 client.
- RabbitMQ AMQP will use port `5672`.
- RabbitMQ management UI will use port `15672`.
- RabbitMQ virtual host will be `/invoice-processing`.
- RabbitMQ topic exchange will be `invoices.events`.
- RabbitMQ routing keys preserve the assignment topic names.
- RabbitMQ credentials are supplied externally.
- RabbitMQ retry will use TTL and dead-letter routing.
- RabbitMQ topology details are documented in [rabbitmq-topology.md](rabbitmq-topology.md).
- Parser uses mandatory persistent publishing and publisher confirms for RabbitMQ events.
- RabbitMQ publisher failure remains an infrastructure failure.
- Complete Parser orchestration will remove a newly created Redis deduplication key if durable RabbitMQ publication fails.
- Parser processing order is SHA-256 integrity check, XML parsing, invoice ID canonicalization, Redis duplicate registration, Validator RMI validation, `InvoiceEvent` construction, RabbitMQ publication, then TCP acknowledgment.
- Duplicate detection occurs before Validator RMI and RabbitMQ publication.
- Business validation rejection is a successful Parser processing outcome when the `invoices.rejected` event is confirmed and routable.
- Parser retains the Redis deduplication key after successful `invoices.validated` or `invoices.rejected` publication.
- Parser removes the newly created Redis deduplication key after Validator or RabbitMQ infrastructure failure so the invoice can be retried.
- Parser Redis cleanup is compensating behavior, not a distributed transaction.
- No exactly-once guarantee is claimed for Parser processing.
- Parser returns `ACCEPTED` only after confirmed and routable RabbitMQ publication, or when an invoice is a previously registered duplicate.
- Parser returns `REJECTED` for integrity failure, malformed XML, missing invoice ID, Redis failure, Validator infrastructure failure and RabbitMQ publication failure.
- Enrichment consumer transport uses one long-lived RabbitMQ connection.
- Each configured Enrichment consumer uses its own RabbitMQ channel and one consumer registration.
- Enrichment consumer uses manual acknowledgments and finite externally configurable prefetch.
- Enrichment acknowledges `invoices.validated` and `invoices.retry.ready` deliveries only after the required outgoing event publication is confirmed.
- Enrichment permanently rejects malformed JSON, incompatible routing keys, incompatible statuses, missing invoices and missing message IDs without requeue.
- Enrichment handler failures explicitly decide immediate requeue with `InvoiceEventHandlingException`.
- Exchange-rate API failures use delayed retry topology instead of immediate requeue loops.
- Enrichment calculates `totalBAM = originalTotal * rateToBam`, with no line-level rounding and final-only `HALF_UP` rounding to the configured BAM scale.
- Enrichment generates a fresh message ID for every newly published event; invoice ID is the business correlation identifier across stages.
- Enrichment accepts initial attempts as `VALIDATED` with retry count `0`; delayed attempts keep JSON status `RETRY` and must have positive retry count.
- Initial rate unavailability publishes `RETRY` with retry count `1`; later retry failures increment the count until the configured maximum, then publish `FAILED` with the current count.
- Permanent event or invoice data failures are rejected without requeue; temporary infrastructure failures and publisher failures requeue the source delivery.
- Publisher failure after a source delivery gives at-least-once Enrichment delivery and can produce duplicate downstream events.
- No exactly-once guarantee is claimed for Enrichment processing.
- Enrichment business logic remains separate from the RabbitMQ transport foundation.
- Enrichment publishing uses one long-lived RabbitMQ connection.
- Each concurrent Enrichment publish call uses its own RabbitMQ channel.
- Enrichment publishes persistent mandatory `InvoiceEvent` JSON messages and requires publisher confirms.
- Enrichment delayed retry uses queue TTL on `q.enrichment.retry.delay` plus dead-letter routing to `invoices.retry.ready`.
- Enrichment retry delay does not create one scheduled task per invoice.
- Retry count is stored in `InvoiceEvent.retryCount` and duplicated into an AMQP `retry-count` header for routing diagnostics.
- Enrichment startup order is configuration, shared JSON codec, Redis rate cache, API client, cached provider, calculator, event factory, publisher, publisher startup, handler, validated consumer, retry-ready consumer.
- Enrichment shutdown closes retry-ready consumer, validated consumer, publisher and Redis rate cache, then releases its keep-alive latch.
- Approval trusts the Enrichment-produced `totalBam` and `rateSource`; it does not repeat exchange-rate lookup, call Redis, call external HTTP APIs or recalculate currency values.
- Approval automatic-threshold decisions use `BigDecimal.compareTo`, not `BigDecimal.equals`, so numerically equal values with different scale are treated as equal.
- The exact Approval threshold is included in automatic approval: `totalBam <= approval.auto.threshold.bam` publishes `APPROVED`, while larger totals publish `PENDING_APPROVAL`.
- Approval uses one long-lived RabbitMQ publisher connection and one channel per publish call.
- Approval publishes persistent mandatory `InvoiceEvent` JSON messages and requires publisher confirms.
- Approval publisher declares only the shared exchange; downstream queues remain owned by downstream consumers.
- Approval owns and declares durable `q.approval.enriched`, bound to `invoices.enriched`.
- Approval acknowledges an enriched source delivery only after the required approved or pending-approval publication is confirmed and not returned by mandatory routing.
- Approval creates a fresh message ID for every approved or pending-approval event and preserves the source retry count.
- Approval permanently rejects malformed JSON, incompatible routing keys, incompatible statuses, missing message IDs, missing invoices, missing invoice IDs and permanent enriched data problems without requeue.
- Approval outgoing publication failure requeues the enriched input delivery.
- Approval delivery is at least once and duplicate approved or pending-approval events are possible if publication succeeded but source acknowledgment was lost.
- Approval startup order is configuration, shared JSON codec, event factory, publisher, publisher startup, decision handler and enriched consumer.
- Approval shutdown closes the enriched consumer, then the publisher, then releases its keep-alive latch.
- Approval-client consumes `invoices.pending_approval` from its owned durable queue `q.approval-client.pending`.
- Approval-client uses the incoming pending event `messageId` as the local manual-review request ID.
- Approval-client publishes every manual decision with a fresh outgoing message ID.
- Approval-client manual rejection requires a nonblank user reason and trims leading and trailing whitespace.
- Approval-client leaves the RabbitMQ pending delivery unacknowledged while awaiting user action.
- Approval-client JavaFX UI depends on `ApprovalClientOperations`, not RabbitMQ channels, connections, consumers or publishers.
- Approval-client backend startup and shutdown run on a bounded lifecycle executor outside the JavaFX Application Thread.
- Approval-client listener updates are bridged through `UiDispatcher`; the production dispatcher uses `Platform.runLater` when the callback is not already on the JavaFX Application Thread.
- Approval-client reconciles a full pending snapshot after backend startup so listener callbacks that arrive before controller attachment or during startup do not leave the GUI stale.
- Approval-client exposes detached UI-facing pending events so GUI mutation cannot change internal processing state.
- Approval-client GUI callers use asynchronous decision methods and must not perform blocking network work on the GUI thread.
- Approval-client decision `CompletionStage` results are handled asynchronously; the GUI does not call `get()` or `join()` to wait for manual decisions.
- Approval-client keeps requests displayed while a decision is in progress and removes them only after backend resolution through listener removal, successful result handling or snapshot reconciliation.
- Approval-client acknowledges the pending delivery only after the outgoing manual decision publication is confirmed and not returned.
- Approval-client publication failure leaves the request pending so the user can retry the decision.
- Approval-client publication success followed by ACK failure is an uncertain at-least-once outcome shown distinctly in the GUI and may create duplicate decision events after redelivery.
- Approval-client unresolved requests remain unacknowledged and are requeued by RabbitMQ when the client shuts down and closes its consumer connection.
- Approval-client does not claim exactly-once manual-decision behavior.
- Aggregator owns the complete REST-facing invoice state in Redis.
- Aggregator persists `AggregatedInvoiceRecord` JSON records with `invoiceId`, full shared `Invoice`, lifecycle `status`, validation errors, reason, retry count, last message ID, last event timestamp, update timestamp and monotonically increasing version.
- Aggregator complete invoice records use `invoice:{invoiceId}` by default and have no expiration.
- Aggregator processed event markers use `invoice:event:{messageId}` by default, are written after committed CREATED, UPDATED, STALE or NO_CHANGE reductions, and have no expiration.
- Aggregator lifecycle reads use sorted-set indexes: `invoices` for all invoices and `invoices:status:{STATUS}` for status-specific scans.
- Aggregator sorted-set scores are incoming event epoch milliseconds and are used only for ordering, not monetary values.
- Aggregator lifecycle reduction is deterministic and supports first observed events of `VALIDATED`, `REJECTED`, `ENRICHED`, `RETRY`, `FAILED`, `PENDING_APPROVAL` and `APPROVED`.
- Aggregator transition table: `VALIDATED` may stay `VALIDATED` or move to `RETRY` or `ENRICHED`; `RETRY` may stay `RETRY` or move to `ENRICHED` or `FAILED`; `ENRICHED` may stay `ENRICHED` or move to `PENDING_APPROVAL` or `APPROVED`; `PENDING_APPROVAL` may stay `PENDING_APPROVAL` or move to `APPROVED` or `REJECTED`; `APPROVED`, `REJECTED` and `FAILED` may only stay in the same status.
- Aggregator treats `APPROVED`, `REJECTED` and `FAILED` as terminal statuses and rejects regressions as STALE rather than throwing runtime exceptions.
- Aggregator same-status events update only when the incoming event timestamp is strictly newer and material state changes; identical material state is NO_CHANGE and older material changes are STALE.
- Aggregator Redis updates use optimistic WATCH/MULTI/EXEC transactions over the invoice record and exact event marker key so record JSON, event marker, all-invoice index and status indexes commit atomically.
- Aggregator approved client summaries are Redis hashes at `client:{jib}` with exact fields `totalBAM`, `count`, `lastInvoiceId` and `lastUpdated`.
- Aggregator stores approved client summary totals with `BigDecimal.toPlainString()` and never uses Redis floating-point increment commands for money.
- Aggregator includes the exact client summary hash key in the Redis WATCH set for incoming approved events and updates the hash inside the same MULTI/EXEC transaction as invoice state and indexes.
- Aggregator increments approved client summary totals only for newly committed transitions to `APPROVED`; duplicates, stale events, no-change events and repeated approved updates do not increment totals or counts.
- Aggregator message-id idempotency prevents one approved event from being counted twice, while Redis WATCH conflicts retry the complete read/reduce/summary-calculation process for concurrent approvals of the same client.
- Aggregator marks processed stale events so repeated stale redeliveries become duplicate checks rather than repeated reductions.
- Aggregator idempotency is by event `messageId`, converting at-least-once input into idempotent state updates for the same event, but no exactly-once distributed guarantee is claimed.
- Aggregator owns durable queue `q.aggregator.events`, bound exactly to `invoices.validated`, `invoices.rejected`, `invoices.enriched`, `invoices.retry`, `invoices.failed`, `invoices.pending_approval` and `invoices.approved`.
- Aggregator deliberately does not bind `invoices.retry.ready` because retry-ready is an Enrichment-internal transport route rather than a lifecycle status.
- Aggregator uses one long-lived RabbitMQ consumer connection, one channel per configured consumer registration, manual acknowledgments and finite externally configurable prefetch.
- Aggregator rejects malformed JSON, unsupported routing keys, routing/status mismatches and invalid required envelope data without requeue before invoking Redis processing.
- Aggregator acknowledges CREATED, UPDATED, DUPLICATE, STALE and NO_CHANGE repository outcomes because they were deliberately processed or already processed.
- Aggregator nacks temporary Redis or infrastructure processing failures with requeue, while permanent invalid incoming event data is rejected without requeue.
- Aggregator finite consumer concurrency improves throughput, and Redis optimistic transactions remain the source of truth for state integrity when same-invoice events are delivered concurrently.
- Aggregator sends approved UDP multicast notifications only after Redis invoice state and the approved client summary have committed.
- Aggregator UDP multicast notifications are best effort; serialization or local send failure is logged and does not roll back Redis or requeue the RabbitMQ delivery.
- Aggregator sends notifications only for new `APPROVED` transitions and never for duplicate, stale, no-change, non-approved or repeated approved events.
- Aggregator startup order is configuration, shared codecs, reducer, Redis repository, repository processor, notification codec, notification factory, UDP sender startup, notifying processor, routing policy and RabbitMQ consumer startup. Shutdown closes the RabbitMQ consumer, UDP sender and Redis repository in that order.
- UDP multicast currently targets group `239.0.0.1` and port `4446`; no reliable delivery guarantee is claimed.
- Monitor is a multicast-only JavaFX consumer of approved invoice notifications.
- Monitor has no Redis, RabbitMQ or REST dependency and does not poll any service.
- Monitor uses one long-lived UDP multicast socket and one receiver thread per application instance.
- Monitor creates the multicast socket unbound, enables socket address reuse, binds to the configured port, then joins the multicast group so multiple Monitor instances can bind the same port where the operating system supports it.
- Monitor uses the operating system default multicast interface unless `multicast.network.interface` is configured; configured interfaces are validated at receiver startup.
- Monitor parses only the exact received datagram byte range and never parses unused receive-buffer bytes.
- Monitor rejects empty, oversized, malformed or incompatible datagrams without stopping the receive loop.
- Monitor dispatches receiver-thread GUI updates through its own `UiDispatcher`.
- Monitor suppresses only exact duplicate notifications with a bounded local cache.
- Monitor displayed history is bounded by configuration, newest notifications are shown first, and clearing the table does not restart or stop the receiver.
- Monitor multicast has no replay or reliability guarantee; closing one Monitor does not affect Aggregator or other Monitor instances.
- Malformed XML and integrity failures remain in the Watcher inbox under the current Watcher retry behavior.
- Parser TCP service will use port `5000`.
- RMI registry will use port `1099`.
- REST API will use port `8080`.
- REST API is a read-only HTTP projection over Aggregator-owned Redis state.
- REST API depends on `common` contracts, not on Aggregator service implementation classes.
- REST API does not use RabbitMQ, UDP multicast or inter-service HTTP calls as a data source.
- REST API list reads use sorted-set indexes instead of `KEYS` or `SCAN`, preserving newest-first index order.
- REST API public status values are `approved`, `rejected`, `failed` and `pending`; `pending` maps to `PENDING_APPROVAL`, while retry statuses remain internal.
- REST API statistics use exact `BigDecimal` arithmetic; `averageBAM` is calculated only over invoices whose positive BAM amount is known.
- REST API separates Redis repository, query service and Jersey resource responsibilities.
- REST API maps invalid requests to JSON `400`, missing resources to JSON `404`, unavailable Redis to JSON `503`, corrupt Redis projection data to JSON `500` and unexpected failures to safe JSON `500`.
- REST API startup order is configuration, shared aggregate JSON codec, Redis query repository, query service and embedded Grizzly HTTP server; shutdown closes HTTP before Redis.
- Invoice Generator is an offline deterministic dataset generator and does not start or contact Watcher, Parser, RabbitMQ, Redis, REST or the exchange-rate API.
- Invoice Generator creates at least 100 unique invoice IDs by default, with default scenario counts of 55 automatic-approval candidates, 25 pending-approval candidates and 20 Validator-invalid invoices.
- Invoice Generator duplicate-ID files and malformed XML files are extra fixtures and do not count toward the unique-invoice requirement.
- Invoice Generator uses exact `BigDecimal` arithmetic for source totals and never uses floating-point money calculations.
- Invoice Generator determinism is based on a configurable seed and supplied `Clock`; the same configuration, seed and clock date produce the same file order, IDs, invoice data and manifest rows.
- Invoice Generator writes complete XML files into staging before publishing them into the Watcher inbox, and uses atomic moves where the filesystem supports them so Watcher does not observe partial XML.
- Invoice Generator burst mode safely stresses Watcher by staging the full dataset before sequential release into the inbox.
- Invoice Generator manifest rows are the expected-outcome source for generated unique, duplicate and malformed files.
- Invoice Generator does not call a live exchange-rate API; foreign-currency approval expectations are conditional on healthy enrichment and ordinary positive exchange rates.
- UDP multicast will use group `239.0.0.1` and port `4446`.
- TCP frame format:

```text
[filename length: 4-byte big-endian integer]
[filename: UTF-8 bytes]
[XML length: 4-byte big-endian integer]
[XML content: raw bytes]
[SHA-256 of XML content: exactly 32 bytes]
```

- Filename length and XML length are signed Java integers, but negative values are rejected by the codec.
- Zero-length XML is structurally allowed by the frame codec and will later fail XML parsing.
- The shared TCP frame codec enforces configurable maximum filename and XML lengths before allocating arrays.
- SHA-256 verification is the Parser responsibility; the codec only transports the supplied 32 hash bytes.
- SHA-256 remains raw 32-byte data on the wire and is not converted to hexadecimal for transport.
- TCP acknowledgment frame format:

```text
[status: 1 unsigned byte]
[filename length: 4-byte big-endian integer]
[filename: UTF-8 bytes]
[message length: 4-byte big-endian integer]
[message: UTF-8 bytes]
```

- Acknowledgment status value `1` means `ACCEPTED`; status value `0` means `REJECTED`; all other status values are invalid.
- Watcher moves a file only after receiving `ACCEPTED` for the matching filename.
- `REJECTED` keeps the file outside processed storage and logs the reason.
- Watcher creates one TCP connection per invoice.
- One Parser TCP connection transfers one invoice frame and one acknowledgment frame, then the connection is closed.
- `ACCEPTED` and `REJECTED` are valid TCP protocol responses.
- Watcher transport failures are represented separately as `ParserCommunicationException`.
- Watcher verifies that the acknowledgment filename exactly matches the sent filename.
- Watcher monitors the configured inbox folder with Java `WatchService`.
- Watcher also runs initial and periodic reconciliation scans so files are not lost when startup or file-system events are missed.
- The inbox folder is the durable retry buffer until a file is moved to processed storage.
- Watcher processes files with a fixed worker count and a bounded in-memory queue.
- If the Watcher queue is full, the file remains in the inbox and a later reconciliation scan retries it.
- Watcher tracks queued and processing files by normalized absolute path to avoid concurrent duplicate processing of the same file.
- Watcher accepts only regular, non-symlink `.xml` files directly inside the inbox folder.
- Watcher waits for repeated unchanged file size and last-modified timestamps before reading a file.
- Watcher rechecks file metadata after reading; changed files are retried later instead of being sent.
- Oversized XML files are rejected before reading so no oversized byte array is allocated.
- Rejected, unstable, unreadable, communication-failed, and move-failed files remain in the inbox and are retried after the configured delay.
- Watcher does not create one scheduled task per failed file; retry timing is enforced during reconciliation scans.
- Watcher moves a file only after receiving `ACCEPTED` for the matching filename.
- Watcher prefers atomic moves to processed storage and falls back to a normal move when atomic move is unavailable.
- Watcher never overwrites an existing processed file; destination filename collisions receive a numeric suffix.
- Watcher delivery is currently at least once. If Parser accepts an invoice but the processed move fails, Watcher may send the file again later.
- Future Redis-based duplicate protection will make accepted invoice handling idempotent.
- Parser TCP transport uses a bounded fixed worker pool.
- `CallerRunsPolicy` provides backpressure when the Parser TCP task queue is full.
- Malformed TCP frames are isolated to their individual client connections and do not stop the server.
- ACK filename must match the incoming frame filename.
- Configuration values will later be moved to external properties files.
