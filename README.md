# Invoice Processing System

University Java project skeleton for an invoice processing system built as a Maven multi-module application.

Business logic has not been implemented yet. The current repository only contains the initial module structure and minimal runnable entry points.

## Modules

| Module | Purpose |
| --- | --- |
| `common` | Shared DTOs, enums, contracts and constants later. |
| `watcher-service` | File watching service skeleton. |
| `parser-service` | Parser service skeleton. |
| `validator-service` | Validator service skeleton. |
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
