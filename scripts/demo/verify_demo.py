#!/usr/bin/env python3
"""Manifest-driven demo verifier for the invoice-processing system."""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import os
import shlex
import sys
import tempfile
import time
import urllib.error
import urllib.request
from collections import Counter
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation
from pathlib import Path


REQUIRED_COLUMNS = {
    "sequence",
    "fileName",
    "invoiceId",
    "scenario",
    "uniqueInvoice",
    "duplicateOf",
    "expectedParserResult",
    "expectedValidatorResult",
    "expectedApprovalPath",
    "currency",
    "sourceTotal",
    "notes",
}

FOREIGN_APPROVAL_STATUSES = {
    "VALID_AUTO_FOREIGN": "APPROVED",
    "VALID_PENDING_FOREIGN": "PENDING_APPROVAL",
}
VALIDATOR_INVALID_PREFIX = "INVALID_"
BAM_AUTO_SCENARIOS = {"VALID_AUTO_BAM"}
BAM_PENDING_SCENARIOS = {"VALID_PENDING_BAM"}
TERMINAL_STATUSES = {"APPROVED", "REJECTED", "FAILED"}
CONDITIONAL_FOREIGN_STATUSES = {"APPROVED", "PENDING_APPROVAL", "RETRY", "FAILED"}


class VerificationFailure(Exception):
    pass


@dataclass(frozen=True)
class ManifestRow:
    sequence: int
    file_name: str
    invoice_id: str
    scenario: str
    unique_invoice: bool
    duplicate_of: str
    expected_parser_result: str
    expected_validator_result: str
    expected_approval_path: str
    currency: str
    source_total: str
    notes: str


@dataclass(frozen=True)
class Manifest:
    path: Path
    rows: list[ManifestRow]
    summary: dict[str, int]

    @property
    def unique_rows(self) -> list[ManifestRow]:
        return [row for row in self.rows if row.unique_invoice]

    @property
    def unique_invoice_ids(self) -> set[str]:
        return {row.invoice_id for row in self.unique_rows}

    @property
    def duplicate_rows(self) -> list[ManifestRow]:
        return [row for row in self.rows if row.scenario == "DUPLICATE_ID"]

    @property
    def malformed_rows(self) -> list[ManifestRow]:
        return [row for row in self.rows if row.scenario == "MALFORMED_XML"]

    @property
    def parser_success_rows(self) -> list[ManifestRow]:
        return [row for row in self.rows if parser_result_is_success(row)]

    @property
    def parser_negative_rows(self) -> list[ManifestRow]:
        return [row for row in self.rows if not parser_result_is_success(row)]

    @property
    def validator_invalid_rows(self) -> list[ManifestRow]:
        return [row for row in self.unique_rows if row.scenario.startswith(VALIDATOR_INVALID_PREFIX)]

    @property
    def bam_auto_rows(self) -> list[ManifestRow]:
        return [row for row in self.unique_rows if row.scenario in BAM_AUTO_SCENARIOS]

    @property
    def bam_pending_rows(self) -> list[ManifestRow]:
        return [row for row in self.unique_rows if row.scenario in BAM_PENDING_SCENARIOS]

    @property
    def foreign_rows(self) -> list[ManifestRow]:
        return [row for row in self.unique_rows if row.scenario in FOREIGN_APPROVAL_STATUSES]

    @property
    def pending_intended_rows(self) -> list[ManifestRow]:
        return [
            row for row in self.unique_rows
            if row.scenario in BAM_PENDING_SCENARIOS or row.scenario == "VALID_PENDING_FOREIGN"
        ]


@dataclass(frozen=True)
class PendingSnapshot:
    records: list[dict]
    invoice_ids: set[str]
    duplicate_invoice_ids: set[str]
    current_run_invoice_ids: set[str]
    foreign_invoice_ids: set[str]

    @property
    def total_rows(self) -> int:
        return len(self.records)

    @property
    def total_unique(self) -> int:
        return len(self.invoice_ids)

    @property
    def current_run_unique_count(self) -> int:
        return len(self.current_run_invoice_ids)


def load_run_env(path: Path) -> dict[str, str]:
    if not path.is_file():
        raise VerificationFailure(f"run.env not found: {path}")
    env: dict[str, str] = {}
    for line_number, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        try:
            parts = shlex.split(line, posix=True)
        except ValueError as exc:
            raise VerificationFailure(f"Invalid run.env line {line_number}: {exc}") from exc
        if len(parts) != 1 or "=" not in parts[0]:
            raise VerificationFailure(f"Invalid run.env assignment at line {line_number}")
        key, value = parts[0].split("=", 1)
        env[key] = value
    return env


def parse_bool(value: str, field: str, sequence: int) -> bool:
    normalized = value.strip().lower()
    if normalized == "true":
        return True
    if normalized == "false":
        return False
    raise VerificationFailure(f"Invalid boolean {field} at sequence {sequence}: {value!r}")


def read_manifest(path: Path) -> Manifest:
    if not path.is_file():
        raise VerificationFailure(f"Manifest not found: {path}")
    summary: dict[str, int] = {}
    data_lines: list[str] = []
    with path.open("r", encoding="utf-8", newline="") as handle:
        for raw_line in handle:
            if raw_line.startswith("#"):
                comment = raw_line[1:].strip()
                if comment:
                    parts = next(csv.reader([comment]))
                    if len(parts) == 2 and parts[1].strip().isdigit():
                        summary[parts[0].strip()] = int(parts[1].strip())
                continue
            if raw_line.strip():
                data_lines.append(raw_line)

    if not data_lines:
        raise VerificationFailure("Manifest has no CSV header")

    reader = csv.DictReader(data_lines)
    columns = set(reader.fieldnames or [])
    missing = sorted(REQUIRED_COLUMNS - columns)
    if missing:
        raise VerificationFailure(f"Manifest missing required columns: {', '.join(missing)}")

    rows: list[ManifestRow] = []
    file_names: set[str] = set()
    seen_sequences: set[int] = set()
    for raw in reader:
        try:
            sequence = int((raw["sequence"] or "").strip())
        except ValueError as exc:
            raise VerificationFailure(f"Invalid manifest sequence: {raw.get('sequence')!r}") from exc
        if sequence in seen_sequences:
            raise VerificationFailure(f"Duplicate manifest sequence: {sequence}")
        seen_sequences.add(sequence)
        file_name = (raw["fileName"] or "").strip()
        if not file_name:
            raise VerificationFailure(f"Blank fileName at sequence {sequence}")
        if file_name in file_names:
            raise VerificationFailure(f"Duplicate manifest fileName: {file_name}")
        file_names.add(file_name)
        row = ManifestRow(
            sequence=sequence,
            file_name=file_name,
            invoice_id=(raw["invoiceId"] or "").strip(),
            scenario=(raw["scenario"] or "").strip(),
            unique_invoice=parse_bool(raw["uniqueInvoice"] or "", "uniqueInvoice", sequence),
            duplicate_of=(raw["duplicateOf"] or "").strip(),
            expected_parser_result=(raw["expectedParserResult"] or "").strip(),
            expected_validator_result=(raw["expectedValidatorResult"] or "").strip(),
            expected_approval_path=(raw["expectedApprovalPath"] or "").strip(),
            currency=(raw["currency"] or "").strip(),
            source_total=(raw["sourceTotal"] or "").strip(),
            notes=(raw["notes"] or "").strip(),
        )
        rows.append(row)

    expected_sequences = set(range(1, len(rows) + 1))
    if seen_sequences != expected_sequences:
        raise VerificationFailure("Manifest sequences must be contiguous starting at 1")

    if "totalFiles" in summary and summary["totalFiles"] != len(rows):
        raise VerificationFailure(f"Manifest totalFiles={summary['totalFiles']} but has {len(rows)} rows")

    unique_rows = [row for row in rows if row.unique_invoice]
    if "uniqueInvoiceIds" in summary and summary["uniqueInvoiceIds"] != len(unique_rows):
        raise VerificationFailure(
            f"Manifest uniqueInvoiceIds={summary['uniqueInvoiceIds']} but has {len(unique_rows)} uniqueInvoice rows"
        )

    unique_ids = {row.invoice_id for row in unique_rows}
    if len(unique_ids) != len(unique_rows):
        raise VerificationFailure("Manifest contains duplicate unique invoice IDs")
    for row in unique_rows:
        if not row.invoice_id:
            raise VerificationFailure(f"Unique manifest row has blank invoiceId at sequence {row.sequence}")
        if row.scenario == "MALFORMED_XML":
            raise VerificationFailure("Malformed fixture must not be marked uniqueInvoice=true")
    for row in rows:
        if row.scenario == "DUPLICATE_ID":
            if row.unique_invoice:
                raise VerificationFailure("Duplicate fixture must not be marked uniqueInvoice=true")
            if not row.duplicate_of or row.duplicate_of not in unique_ids:
                raise VerificationFailure(f"Duplicate fixture references unknown invoiceId: {row.duplicate_of}")
        if row.scenario == "MALFORMED_XML" and row.unique_invoice:
            raise VerificationFailure("Malformed fixture counted as unique")

    return Manifest(path=path, rows=rows, summary=summary)


def fetch_json(url: str, timeout: float = 5.0):
    try:
        with urllib.request.urlopen(url, timeout=timeout) as response:
            payload = response.read().decode("utf-8")
            return json.loads(payload)
    except urllib.error.HTTPError as exc:
        payload = exc.read().decode("utf-8", "replace")
        raise VerificationFailure(f"HTTP {exc.code} for {url}: {payload[:200]}") from exc
    except (OSError, urllib.error.URLError, json.JSONDecodeError) as exc:
        raise VerificationFailure(f"Could not fetch JSON from {url}: {exc}") from exc


def rest_url(env: dict[str, str], suffix: str) -> str:
    base = env.get("REST_BASE_URL")
    if not base:
        raise VerificationFailure("REST_BASE_URL missing from run.env")
    return base.rstrip("/") + "/" + suffix.lstrip("/")


def poll_run_records(env: dict[str, str], manifest: Manifest, timeout_seconds: float, interval_seconds: float):
    prefix = env.get("GENERATOR_INVOICE_ID_PREFIX", "")
    if not prefix:
        raise VerificationFailure("GENERATOR_INVOICE_ID_PREFIX missing from run.env")
    deadline = time.time() + timeout_seconds
    last_records = []
    while time.time() <= deadline:
        payload = fetch_json(rest_url(env, "invoices"))
        if not isinstance(payload, list):
            raise VerificationFailure("GET /api/invoices did not return an array")
        seen: set[str] = set()
        run_records = []
        for record in payload:
            if not isinstance(record, dict):
                raise VerificationFailure("REST invoice list contains a non-object record")
            invoice_id = str(record.get("invoiceId", ""))
            if invoice_id in seen:
                raise VerificationFailure(f"Duplicate invoice ID in REST response: {invoice_id}")
            seen.add(invoice_id)
            if invoice_id.startswith(prefix):
                run_records.append(record)
        last_records = run_records
        found = {str(record.get("invoiceId", "")) for record in run_records}
        if manifest.unique_invoice_ids <= found:
            return run_records
        time.sleep(interval_seconds)
    missing = sorted(manifest.unique_invoice_ids - {str(record.get("invoiceId", "")) for record in last_records})
    raise VerificationFailure(f"Timed out waiting for REST records; missing {len(missing)}: {', '.join(missing[:10])}")


def extract_invoice_records(payload, endpoint_name: str) -> list[dict]:
    records = None
    if isinstance(payload, list):
        records = payload
    elif isinstance(payload, dict):
        for field in ("invoices", "items", "data", "content"):
            value = payload.get(field)
            if isinstance(value, list):
                records = value
                break
    if records is None:
        raise VerificationFailure(f"{endpoint_name} did not return an invoice list or supported wrapper")
    for record in records:
        if not isinstance(record, dict):
            raise VerificationFailure(f"{endpoint_name} contains a non-object invoice record")
    return records


def pending_snapshot_from_payload(payload, manifest: Manifest) -> PendingSnapshot:
    records = extract_invoice_records(payload, "GET /api/invoices?status=pending")
    invoice_ids: set[str] = set()
    duplicate_invoice_ids: set[str] = set()
    for record in records:
        invoice_id = str(record.get("invoiceId", "")).strip()
        if not invoice_id:
            raise VerificationFailure("Pending REST response contains a blank invoiceId")
        if invoice_id in invoice_ids:
            duplicate_invoice_ids.add(invoice_id)
        invoice_ids.add(invoice_id)
    current_run_invoice_ids = invoice_ids & manifest.unique_invoice_ids
    foreign_invoice_ids = invoice_ids - manifest.unique_invoice_ids
    return PendingSnapshot(
        records=records,
        invoice_ids=invoice_ids,
        duplicate_invoice_ids=duplicate_invoice_ids,
        current_run_invoice_ids=current_run_invoice_ids,
        foreign_invoice_ids=foreign_invoice_ids,
    )


def poll_pending_snapshot(env: dict[str, str], manifest: Manifest, timeout_seconds: float, interval_seconds: float) -> PendingSnapshot:
    deadline = time.time() + timeout_seconds
    previous_ids: set[str] | None = None
    last_snapshot: PendingSnapshot | None = None
    while True:
        payload = fetch_json(rest_url(env, "invoices?status=pending"))
        snapshot = pending_snapshot_from_payload(payload, manifest)
        if previous_ids == snapshot.invoice_ids:
            return snapshot
        previous_ids = set(snapshot.invoice_ids)
        last_snapshot = snapshot
        if time.time() >= deadline:
            break
        time.sleep(interval_seconds)
    if last_snapshot is None:
        raise VerificationFailure("Could not read pending invoices from REST")
    raise VerificationFailure(
        "Timed out waiting for stable pending REST result; "
        f"latest current-run pending={last_snapshot.current_run_unique_count} "
        f"total REST pending={last_snapshot.total_unique}"
    )


def index_records(records: list[dict]) -> dict[str, dict]:
    indexed: dict[str, dict] = {}
    for record in records:
        invoice_id = str(record.get("invoiceId", ""))
        if invoice_id in indexed:
            raise VerificationFailure(f"Duplicate run invoice record: {invoice_id}")
        indexed[invoice_id] = record
    return indexed


def record_status(record: dict) -> str:
    return str(record.get("status", "")).upper()


def invoice_total_bam(record: dict) -> Decimal | None:
    invoice = record.get("invoice") or {}
    value = invoice.get("totalBam")
    if value is None:
        return None
    try:
        return Decimal(str(value))
    except InvalidOperation as exc:
        raise VerificationFailure(f"Invalid totalBam for {record.get('invoiceId')}: {value}") from exc


def invoice_rate_source(record: dict):
    invoice = record.get("invoice") or {}
    return invoice.get("rateSource")


def invoice_jib(record: dict) -> str:
    invoice = record.get("invoice") or {}
    client = invoice.get("client") or {}
    return str(client.get("jib", ""))


def timestamp_for_latest(record: dict) -> str:
    return str(record.get("updatedAt") or record.get("lastEventTimestamp") or "")


def assert_manifest(manifest: Manifest) -> dict:
    if len(manifest.unique_rows) < 100:
        raise VerificationFailure("Manifest must contain at least 100 unique invoices")
    if len(manifest.malformed_rows) and any(row.unique_invoice for row in manifest.malformed_rows):
        raise VerificationFailure("Malformed fixtures must not count as unique")
    return manifest_counts(manifest)


def manifest_counts(manifest: Manifest) -> dict:
    return {
        "generatedFiles": len(manifest.rows),
        "manifestUniqueInvoices": len(manifest.unique_rows),
        "duplicateFixtureCount": len(manifest.duplicate_rows),
        "malformedFixtureCount": len(manifest.malformed_rows),
    }


def parser_result_is_success(row: ManifestRow) -> bool:
    return row.expected_parser_result.upper() in {"ACCEPTED", "PARSES"}


def assert_watcher_files(env: dict[str, str], manifest: Manifest, settle_seconds: float = 5.0):
    inbox = Path(env["INBOX_DIR"])
    processed = Path(env["PROCESSED_DIR"])
    expected_processed = {row.file_name for row in manifest.parser_success_rows}
    deadline = time.time() + settle_seconds
    while time.time() <= deadline:
        inbox_xml = {path.name for path in inbox.glob("*.xml")}
        processed_xml = {path.name for path in processed.glob("*.xml")}
        if not (expected_processed & inbox_xml) and expected_processed <= processed_xml:
            return
        time.sleep(0.5)
    inbox_xml = {path.name for path in inbox.glob("*.xml")}
    processed_xml = {path.name for path in processed.glob("*.xml")}
    missing_processed = sorted(expected_processed - processed_xml)
    still_in_inbox = sorted(expected_processed & inbox_xml)
    if missing_processed or still_in_inbox:
        raise VerificationFailure(
            f"Watcher file movement incomplete; missing processed={missing_processed[:10]} still inbox={still_in_inbox[:10]}"
        )


def file_log_contains(path_value: str | None, filename: str, markers: tuple[str, ...]) -> bool:
    if not path_value:
        return False
    path = Path(path_value)
    if not path.is_file():
        return False
    try:
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            if filename in line and all(marker in line for marker in markers):
                return True
    except OSError:
        return False
    return False


def assert_parser_negative_fixtures(env: dict[str, str], manifest: Manifest, indexed: dict[str, dict]):
    inbox = Path(env["INBOX_DIR"])
    processed = Path(env["PROCESSED_DIR"])
    missing_evidence = [
        row.file_name
        for row in manifest.parser_negative_rows
        if row.invoice_id in indexed
        or not (inbox / row.file_name).is_file()
        or (processed / row.file_name).exists()
        or not file_log_contains(
            env.get("WATCHER_LOG_FILE"), f"filename={row.file_name} ", ("REJECTED acknowledgment",)
        )
    ]
    if missing_evidence:
        raise VerificationFailure(
            f"Parser-negative fixture evidence missing for files={missing_evidence[:10]}"
        )


def assert_initial(env: dict[str, str], manifest: Manifest, args) -> dict:
    assert_manifest(manifest)
    assert_watcher_files(env, manifest, settle_seconds=args.timeout_seconds)
    records = poll_run_records(env, manifest, args.timeout_seconds, args.poll_interval_seconds)
    indexed = index_records(records)
    assert_parser_negative_fixtures(env, manifest, indexed)
    unexpected = sorted(set(indexed) - manifest.unique_invoice_ids)
    if unexpected:
        raise VerificationFailure(f"Unexpected run-prefixed REST records: {', '.join(unexpected[:10])}")

    status_counts: dict[str, int] = {}
    foreign_outcomes: dict[str, int] = {}
    for row in manifest.unique_rows:
        record = indexed.get(row.invoice_id)
        if record is None:
            raise VerificationFailure(f"Missing REST record for unique invoice {row.invoice_id}")
        status = record_status(record)
        status_counts[status] = status_counts.get(status, 0) + 1
        if row in manifest.validator_invalid_rows:
            if status != "REJECTED":
                raise VerificationFailure(f"Validator-invalid invoice {row.invoice_id} expected REJECTED, got {status}")
            if not record.get("validationErrors"):
                raise VerificationFailure(f"Validator-invalid invoice {row.invoice_id} has no validationErrors")
        if row in manifest.bam_auto_rows:
            if status != "APPROVED":
                raise VerificationFailure(f"BAM auto invoice {row.invoice_id} expected APPROVED, got {status}")
        if row in manifest.bam_pending_rows:
            if status != "PENDING_APPROVAL":
                raise VerificationFailure(f"BAM pending invoice {row.invoice_id} expected PENDING_APPROVAL, got {status}")
        if row in manifest.foreign_rows:
            if args.strict_fx:
                expected = FOREIGN_APPROVAL_STATUSES[row.scenario]
                if status != expected:
                    raise VerificationFailure(f"Strict FX invoice {row.invoice_id} expected {expected}, got {status}")
            elif status not in CONDITIONAL_FOREIGN_STATUSES:
                raise VerificationFailure(f"Foreign invoice {row.invoice_id} has unexpected conditional status {status}")
            foreign_outcomes[status] = foreign_outcomes.get(status, 0) + 1

        if status in {"APPROVED", "PENDING_APPROVAL"}:
            total = invoice_total_bam(record)
            if total is None or total <= Decimal("0"):
                raise VerificationFailure(f"{status} invoice {row.invoice_id} must have positive totalBam")
            if invoice_rate_source(record) is None:
                raise VerificationFailure(f"{status} invoice {row.invoice_id} must have rateSource")
        if status == "FAILED" and not record.get("reason"):
            raise VerificationFailure(f"FAILED invoice {row.invoice_id} must have a safe reason")
        if status == "REJECTED" and row.scenario not in {"DUPLICATE_ID", "MALFORMED_XML"}:
            if row.expected_validator_result.upper() == "VALID" and row.expected_approval_path.upper() != "PENDING_APPROVAL":
                raise VerificationFailure(f"Unexpected approval rejection for {row.invoice_id}")

    report = manifest_counts(manifest)
    report.update({
        "restRecordsFound": len(indexed),
        "missing": 0,
        "foreignConditionalOutcomes": foreign_outcomes,
        "statusCounts": status_counts,
    })
    return report


def assert_client_summaries(env: dict[str, str], records: list[dict]) -> list[dict]:
    groups: dict[str, list[dict]] = {}
    for record in records:
        if record_status(record) != "APPROVED":
            continue
        jib = invoice_jib(record)
        if not jib:
            raise VerificationFailure(f"Approved invoice {record.get('invoiceId')} has no client JIB")
        groups.setdefault(jib, []).append(record)

    summaries = []
    for jib, approved in groups.items():
        total = sum((invoice_total_bam(record) or Decimal("0")) for record in approved)
        latest = max(approved, key=timestamp_for_latest)
        payload = fetch_json(rest_url(env, f"clients/{jib}/summary"))
        summary_total = Decimal(str(payload.get("totalBAM")))
        if summary_total != total:
            raise VerificationFailure(f"Client {jib} totalBAM mismatch: summary={summary_total} expected={total}")
        if int(payload.get("count")) != len(approved):
            raise VerificationFailure(f"Client {jib} count mismatch")
        if payload.get("lastInvoiceId") != latest.get("invoiceId"):
            raise VerificationFailure(f"Client {jib} lastInvoiceId mismatch")
        try:
            dt.datetime.fromisoformat(str(payload.get("lastUpdated")).replace("Z", "+00:00"))
        except ValueError as exc:
            raise VerificationFailure(f"Client {jib} lastUpdated is not ISO timestamp") from exc
        summaries.append({"jib": jib, "count": len(approved), "totalBAM": str(total)})
    return summaries


def assert_stats(env: dict[str, str], current_records: list[dict]):
    payload = fetch_json(rest_url(env, "stats"))
    for field in ("totalInvoices", "totalBAM", "averageBAM", "pendingCount"):
        if field not in payload:
            raise VerificationFailure(f"GET /api/stats missing {field}")
    if int(payload["totalInvoices"]) < len(current_records):
        raise VerificationFailure("Global totalInvoices is smaller than current run record count")
    current_pending = sum(1 for record in current_records if record_status(record) == "PENDING_APPROVAL")
    if int(payload["pendingCount"]) < current_pending:
        raise VerificationFailure("Global pendingCount is smaller than current run pending count")
    Decimal(str(payload["totalBAM"]))
    Decimal(str(payload["averageBAM"]))
    return payload


def assert_final(env: dict[str, str], manifest: Manifest, args) -> dict:
    records = poll_run_records(env, manifest, args.timeout_seconds, args.poll_interval_seconds)
    indexed = index_records(records)
    manual_approved = []
    manual_rejected = []
    for row in manifest.pending_intended_rows:
        invoice_id = row.invoice_id
        record = indexed[invoice_id]
        status = record_status(record)
        reason = str(record.get("reason") or "").strip()
        if status == "APPROVED":
            if reason == "MANUAL_APPROVED":
                manual_approved.append(invoice_id)
        elif status == "REJECTED":
            prefix = "MANUAL_REJECTED:"
            if not reason.startswith(prefix) or not reason.removeprefix(prefix).strip():
                raise VerificationFailure(f"Manual rejection {invoice_id} requires a nonblank manual reason")
            manual_rejected.append(invoice_id)
        elif status == "PENDING_APPROVAL":
            continue
        elif row.scenario == "VALID_PENDING_FOREIGN" and status in {"RETRY", "FAILED"}:
            continue
        else:
            raise VerificationFailure(f"Pending-intended invoice {invoice_id} has unexpected final status {status}")
    if not manual_approved:
        raise VerificationFailure("Final verification requires at least one manual approval")
    if not manual_rejected:
        raise VerificationFailure("Final verification requires at least one manual rejection")

    summaries = assert_client_summaries(env, records)
    stats = assert_stats(env, records)
    pending_snapshot = poll_pending_snapshot(env, manifest, args.timeout_seconds, args.poll_interval_seconds)
    if pending_snapshot.current_run_unique_count and not args.allow_pending:
        raise VerificationFailure(
            "Final verification requires zero current-run pending invoices; "
            f"current-run pending={pending_snapshot.current_run_unique_count} "
            f"total REST pending={pending_snapshot.total_unique}"
        )
    report = manifest_counts(manifest)
    report.update({
        "restRecordsFound": len(indexed),
        "statusCounts": dict(Counter(record_status(record) for record in records)),
        "manualApprovals": len(manual_approved),
        "manualRejections": len(manual_rejected),
        "remainingPending": pending_snapshot.current_run_unique_count,
        "currentRunPendingUnique": pending_snapshot.current_run_unique_count,
        "totalRestPendingRows": pending_snapshot.total_rows,
        "totalRestPendingUnique": pending_snapshot.total_unique,
        "duplicatePendingInvoiceIds": sorted(pending_snapshot.duplicate_invoice_ids),
        "foreignPendingInvoiceIds": sorted(pending_snapshot.foreign_invoice_ids),
        "clientSummariesChecked": len(summaries),
        "stats": stats,
    })
    return report


def write_json_report(path: Path, report: dict):
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=path.name + ".", suffix=".tmp", dir=str(path.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(report, handle, indent=2, sort_keys=True)
            handle.write("\n")
        os.replace(tmp_name, path)
    finally:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)


def print_report(report: dict):
    counts = report.get("statusCounts", {})
    print("Demo verification summary")
    print(f"  generated files:          {report.get('generatedFiles', 0)}")
    print(f"  manifest unique invoices: {report.get('manifestUniqueInvoices', 0)}")
    print(f"  REST records for run:     {report.get('restRecordsFound', 0)}")
    print(f"  approved:                 {counts.get('APPROVED', 0)}")
    print(f"  pending:                  {counts.get('PENDING_APPROVAL', report.get('remainingPending', 0))}")
    print(f"  rejected:                 {counts.get('REJECTED', 0)}")
    print(f"  retry:                    {counts.get('RETRY', 0)}")
    print(f"  failed:                   {counts.get('FAILED', 0)}")
    print(f"  missing:                  {report.get('missing', 0)}")
    print(f"  duplicate fixtures:       {report.get('duplicateFixtureCount', 0)}")
    print(f"  malformed fixtures:       {report.get('malformedFixtureCount', 0)}")
    foreign = report.get("foreignConditionalOutcomes", {})
    if foreign:
        print(f"  foreign outcomes:         {foreign}")
    if "manualApprovals" in report:
        print(f"  manual approvals:         {report['manualApprovals']}")
        print(f"  manual rejections:        {report['manualRejections']}")
        print(f"  current-run pending:      {report.get('currentRunPendingUnique', report.get('remainingPending', 0))}")
        print(f"  total REST pending:       {report.get('totalRestPendingUnique', 0)}")
        if report.get("totalRestPendingRows", 0) != report.get("totalRestPendingUnique", 0):
            print(f"  REST pending rows:        {report.get('totalRestPendingRows', 0)}")
        duplicate_pending = report.get("duplicatePendingInvoiceIds", [])
        if duplicate_pending:
            print(f"  duplicate pending IDs:    {', '.join(duplicate_pending[:10])}")
        foreign_pending = report.get("foreignPendingInvoiceIds", [])
        if foreign_pending:
            print(f"  foreign pending IDs:      {', '.join(foreign_pending[:10])}")
        print(f"  client summaries checked: {report['clientSummariesChecked']}")


def status_json(env: dict[str, str]):
    services = {}
    for name in [
        "AGGREGATOR", "REST_API", "APPROVAL_SERVICE", "ENRICHMENT", "VALIDATOR",
        "PARSER", "WATCHER", "APPROVAL_CLIENT", "MONITOR",
    ]:
        pid_file = env.get(f"{name}_PID_FILE", "")
        pid = ""
        alive = False
        if pid_file and Path(pid_file).is_file():
            pid = Path(pid_file).read_text(encoding="utf-8").strip()
            alive = pid.isdigit() and Path(f"/proc/{pid}").exists()
        services[name.lower()] = {
            "pid": pid,
            "alive": alive,
            "log": env.get(f"{name}_LOG_FILE", ""),
        }
    payload = {
        "runId": env.get("DEMO_RUN_ID"),
        "redisDatabase": env.get("DEMO_REDIS_DATABASE"),
        "restBaseUrl": env.get("REST_BASE_URL"),
        "services": services,
    }
    print(json.dumps(payload, indent=2, sort_keys=True))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-env", required=True)
    parser.add_argument("--phase", required=True, choices=["manifest-only", "initial", "final", "rest-counts", "status-json"])
    parser.add_argument("--timeout-seconds", type=float, default=120.0)
    parser.add_argument("--poll-interval-seconds", type=float, default=2.0)
    parser.add_argument("--strict-fx", action="store_true")
    parser.add_argument("--allow-pending", action="store_true")
    parser.add_argument("--json-report")
    args = parser.parse_args(argv)

    try:
        env = load_run_env(Path(args.run_env))
        if args.phase == "status-json":
            status_json(env)
            return 0
        manifest = read_manifest(Path(env["MANIFEST_PATH"]))
        if args.phase == "manifest-only":
            report = assert_manifest(manifest)
        elif args.phase == "rest-counts":
            records = poll_run_records(env, manifest, 1.0, 0.1)
            report = manifest_counts(manifest)
            report.update({
                "restRecordsFound": len(records),
                "statusCounts": dict(Counter(record_status(record) for record in records)),
            })
        elif args.phase == "initial":
            report = assert_initial(env, manifest, args)
        else:
            report = assert_final(env, manifest, args)
        print_report(report)
        if args.json_report:
            write_json_report(Path(args.json_report), report)
        return 0
    except VerificationFailure as exc:
        print(f"Verification failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
