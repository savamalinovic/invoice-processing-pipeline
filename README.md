# Invoice Processing System

University Java project skeleton for an invoice processing system built as a Maven multi-module application.

Most service business logic has not been implemented yet. The current repository contains the initial module structure, minimal runnable entry points, the shared domain model in `common`, local validator business rules, and Java RMI exposure for the Validator service.

## Modules

| Module | Purpose |
| --- | --- |
| `common` | Shared invoice domain model and RMI contracts, with shared DTOs, enums and constants added here later. |
| `watcher-service` | File watching service skeleton. |
| `parser-service` | Parser service skeleton. |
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
