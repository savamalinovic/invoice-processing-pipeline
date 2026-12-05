# End-To-End Verification

The demo verifier treats the generator manifest as the source of truth. It uses `uniqueInvoice=true` to identify real business invoices and never counts duplicate or malformed fixtures by parsing XML.

## Stage Matrix

| Stage | Reliable proof | Expected observation |
| --- | --- | --- |
| Generated file | Manifest row and file name | 107 default files, including duplicate and malformed fixtures |
| Watcher ACK and move | File absent from the run inbox and present in the processed directory after TCP `ACCEPTED` | With the default manifest, 105 files move and 2 parser-negative fixtures remain in the inbox |
| Parser integrity/XML/duplicate handling | REST contains one record per unique manifest invoice ID. Watcher logs a TCP `REJECTED` acknowledgment for each parser-negative fixture | Duplicate fixtures create no extra REST record. Parser-negative fixtures create none |
| Validator result | `REJECTED` records have validation errors | Invalid scenarios are rejected with nonempty `validationErrors` |
| Enrichment result | `totalBam` and `rateSource` on enriched statuses | Approved and pending records have positive BAM totals |
| Approval decision | Status `APPROVED` or `PENDING_APPROVAL` | Exact 100.00 BAM is approved; over-100 BAM is pending |
| Aggregator Redis state | REST API returns Aggregator-owned projection | REST list contains each run invoice once |
| Approval multicast | Monitor row after approval | Best effort only; no replay if Monitor starts late |
| REST visibility | `GET /api/invoices`, `GET /api/stats`, client summary endpoint | Run-specific filtering avoids previous-run data |
| GUI observation | Approval Client pending list and Monitor rows | Manual decisions remove pending requests after confirmed publication |

## Failure Scenarios

| Scenario | Expected behavior |
| --- | --- |
| Malformed invoice XML | Parser replies with TCP `REJECTED` without publishing an event. Watcher leaves the file in the inbox and retries it during reconciliation. There is no REST invoice record |
| Duplicate invoice | Duplicate fixture is accepted by Parser duplicate handling but creates no extra Aggregator record |
| Validator rejection | REST record status is `REJECTED` with validation errors |
| Exchange-rate retry/failure | Foreign invoices may remain `RETRY` or become `FAILED` when the rate API/cache is unavailable |
| Exact 100 BAM auto approval | Status is `APPROVED` because the threshold comparison includes equality |
| Over-100 BAM pending | Initial status is `PENDING_APPROVAL`; Approval Client must decide it |
| Manual approval | Pending-intended invoice transitions to `APPROVED`, client summary updates, Monitor may show approved notification |
| Manual rejection | Pending-intended invoice transitions to `REJECTED` with a nonblank reason and no approved multicast notification |
| Monitor started late | REST and Redis remain authoritative, but missed UDP notifications cannot be replayed |
| REST unavailable while processing | RabbitMQ and Redis processing can continue; REST verification waits bounded time and fails clearly if unavailable |
| Process restart | Services can restart for the same run using durable RabbitMQ queues and existing Redis projections. Redis recovery across a Redis server restart depends on its persistence configuration |

## Reliable State Versus Best Effort

RabbitMQ durable queues, publisher confirms, manual acknowledgments, and Redis projections provide the reliable processing trail. REST reads only Aggregator-owned Redis state and is the primary verification layer.

UDP multicast is best effort. Start Monitor before approvals to observe notifications in real time. Missing a multicast row is not proof that the reliable pipeline failed; check REST and logs.

## Manifest-Driven Rules

- `uniqueInvoice=true` rows are the only expected unique business invoices.
- `DUPLICATE_ID` rows must reference an existing unique invoice and must not increase REST record count.
- `MALFORMED_XML` rows must not be marked unique and must not be counted by XML parsing.
- Strict FX verification maps foreign-currency fixture scenarios to the expected lifecycle statuses, `APPROVED` or `PENDING_APPROVAL`. Final verification counts explicit manual decisions for both BAM and foreign-currency pending scenarios.
- The default manifest contains 107 files, comprising 100 unique invoices, 5 duplicate-ID fixtures, and 2 parser-negative XML fixtures. One parser-negative fixture contains truncated XML. The other has invalid numeric content.
- When generator counts change, use the generated manifest rows and their `uniqueInvoice` metadata to count the run.
