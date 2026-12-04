import importlib.util
import json
import sys
import tempfile
import unittest
from decimal import Decimal
from pathlib import Path
from unittest import mock


MODULE_PATH = Path(__file__).resolve().parents[1] / "verify_demo.py"
SPEC = importlib.util.spec_from_file_location("verify_demo", MODULE_PATH)
verify_demo = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = verify_demo
SPEC.loader.exec_module(verify_demo)


def manifest_text(rows):
    lines = [
        f"# totalFiles,{len(rows)}",
        "# uniqueInvoiceIds,100",
        "# validAutoCount,55",
        "# validPendingCount,25",
        "# invalidCount,20",
        "# duplicateFileCount,0",
        "# malformedFileCount,0",
        "sequence,fileName,invoiceId,scenario,uniqueInvoice,duplicateOf,expectedParserResult,expectedValidatorResult,expectedApprovalPath,currency,sourceTotal,notes",
    ]
    lines.extend(rows)
    return "\n".join(lines) + "\n"


def default_rows():
    rows = []
    sequence = 1
    for index in range(55):
        rows.append(row(sequence, f"INV-RUN-A{index:03d}", "VALID_AUTO_BAM", "true", "", "ACCEPTED", "VALID", "APPROVED", "BAM", "100.00"))
        sequence += 1
    for index in range(25):
        rows.append(row(sequence, f"INV-RUN-P{index:03d}", "VALID_PENDING_BAM", "true", "", "ACCEPTED", "VALID", "PENDING_APPROVAL", "BAM", "150.00"))
        sequence += 1
    for index in range(20):
        rows.append(row(sequence, f"INV-RUN-I{index:03d}", "INVALID_EMAIL", "true", "", "ACCEPTED", "INVALID", "REJECTED", "BAM", "10.00"))
        sequence += 1
    return rows


def row(sequence, invoice_id, scenario, unique, duplicate_of, parser, validator, approval, currency, total, file_name=None):
    return ",".join([
        str(sequence),
        file_name or f"invoice-{sequence:03d}.xml",
        invoice_id,
        scenario,
        unique,
        duplicate_of,
        parser,
        validator,
        approval,
        currency,
        total,
        "",
    ])


def record(invoice_id, status, total_bam=None, jib="1234567890123", reason=None, validation_errors=None, updated="2026-06-24T10:00:00Z"):
    invoice = {"id": invoice_id, "client": {"jib": jib}, "totalBam": total_bam, "rateSource": "FIXED"}
    return {
        "invoiceId": invoice_id,
        "invoice": invoice,
        "status": status,
        "reason": reason,
        "validationErrors": validation_errors or [],
        "updatedAt": updated,
        "lastEventTimestamp": updated,
    }


class VerifyDemoTest(unittest.TestCase):
    def write_manifest(self, text):
        path = self.tmp / "manifest.csv"
        path.write_text(text, encoding="utf-8")
        return path

    def setUp(self):
        self.tmp_ctx = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmp_ctx.name)

    def tearDown(self):
        self.tmp_ctx.cleanup()

    def test_manifest_with_100_unique_rows(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        self.assertEqual(100, len(manifest.unique_rows))
        self.assertEqual(100, verify_demo.assert_manifest(manifest)["manifestUniqueInvoices"])

    def test_duplicates_not_counted_as_unique(self):
        rows = default_rows()
        rows.append(row(101, "INV-RUN-A000", "DUPLICATE_ID", "false", "INV-RUN-A000", "ACCEPTED", "DUPLICATE", "NONE", "BAM", "100.00"))
        text = manifest_text(rows).replace("# totalFiles,101", "# totalFiles,101").replace("# duplicateFileCount,0", "# duplicateFileCount,1")
        manifest = verify_demo.read_manifest(self.write_manifest(text))
        self.assertEqual(100, len(manifest.unique_rows))
        self.assertEqual(1, len(manifest.duplicate_rows))

    def test_structurally_valid_malformed_fixture_not_counted_as_unique(self):
        rows = default_rows()
        rows.append(row(101, "", "MALFORMED_XML", "false", "", "REJECTED", "NONE", "NONE", "", "", "invoice-101.xml"))
        text = manifest_text(rows).replace("# malformedFileCount,0", "# malformedFileCount,1")
        manifest = verify_demo.read_manifest(self.write_manifest(text))
        self.assertEqual(100, len(manifest.unique_rows))
        self.assertEqual(1, len(manifest.malformed_rows))

    def test_missing_required_manifest_columns(self):
        path = self.write_manifest("sequence,fileName\n1,invoice.xml\n")
        with self.assertRaises(verify_demo.VerificationFailure):
            verify_demo.read_manifest(path)

    def test_duplicate_filenames(self):
        rows = default_rows()
        rows[1] = rows[1].replace("invoice-002.xml", "invoice-001.xml")
        with self.assertRaises(verify_demo.VerificationFailure):
            verify_demo.read_manifest(self.write_manifest(manifest_text(rows)))

    def test_missing_rest_record(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "fetch_json", return_value=[]):
            with self.assertRaises(verify_demo.VerificationFailure):
                verify_demo.poll_run_records(env, manifest, 0.01, 0.01)

    def test_duplicate_rest_invoice_id(self):
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        duplicate = record("INV-RUN-A000", "APPROVED", "100.00")
        with mock.patch.object(verify_demo, "fetch_json", return_value=[duplicate, duplicate]):
            with self.assertRaises(verify_demo.VerificationFailure):
                verify_demo.poll_run_records(env, manifest, 0.01, 0.01)

    def test_expected_rejected_status(self):
        rows = default_rows()
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(rows)))
        records = self.records_for_manifest(manifest)
        report = self.run_initial(manifest, records)
        self.assertEqual(20, report["statusCounts"]["REJECTED"])

    def test_initial_allows_two_parser_negative_fixtures_remaining_in_inbox(self):
        rows = default_rows()
        rows.append(row(101, "", "MALFORMED_XML", "false", "", "REJECTED_BY_PARSER", "NOT_APPLICABLE", "NOT_APPLICABLE", "", "", "invoice-101.xml"))
        rows.append(row(102, "", "MALFORMED_XML", "false", "", "REJECTED_BY_PARSER", "NOT_APPLICABLE", "NOT_APPLICABLE", "", "", "invoice-102.xml"))
        text = manifest_text(rows).replace("# malformedFileCount,0", "# malformedFileCount,2")
        manifest = verify_demo.read_manifest(self.write_manifest(text))
        self.write_watcher_files(
            processed=[item.file_name for item in manifest.parser_success_rows],
            inbox=[item.file_name for item in manifest.parser_negative_rows],
        )
        records = self.records_for_manifest(manifest)
        env = self.file_env()
        watcher_log = self.tmp / "watcher.log"
        env["WATCHER_LOG_FILE"] = str(watcher_log)
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records):
            with self.assertRaisesRegex(verify_demo.VerificationFailure, "Parser-negative fixture evidence missing"):
                verify_demo.assert_initial(env, manifest, self.args())
            watcher_log.write_text(
                "".join(
                    f"Watcher REJECTED acknowledgment filename={item.file_name} message=Invoice XML could not be parsed\n"
                    for item in manifest.parser_negative_rows
                ),
                encoding="utf-8",
            )
            report = verify_demo.assert_initial(env, manifest, self.args())
        self.assertEqual(2, report["malformedFixtureCount"])

    def test_valid_invoice_remaining_in_inbox_fails_watcher_verification(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        valid_file = manifest.parser_success_rows[0].file_name
        self.write_watcher_files(
            processed=[item.file_name for item in manifest.parser_success_rows[1:]],
            inbox=[valid_file],
        )
        with self.assertRaises(verify_demo.VerificationFailure):
            verify_demo.assert_watcher_files(self.file_env(), manifest, settle_seconds=0.01)

    def test_exact_100_approved_status(self):
        rows = [row(1, "INV-RUN-A000", "VALID_AUTO_BAM", "true", "", "ACCEPTED", "VALID", "APPROVED", "BAM", "100.00")]
        rows.extend(default_rows()[1:])
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(rows)))
        records = self.records_for_manifest(manifest)
        self.run_initial(manifest, records)
        self.assertEqual("APPROVED", records[0]["status"])

    def test_pending_initial_status(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        records = self.records_for_manifest(manifest)
        report = self.run_initial(manifest, records)
        self.assertEqual(25, report["statusCounts"]["PENDING_APPROVAL"])

    def test_foreign_conditional_status(self):
        rows = default_rows()
        rows[0] = row(1, "INV-RUN-F000", "VALID_AUTO_FOREIGN", "true", "", "ACCEPTED", "VALID", "APPROVED", "EUR", "10.00")
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(rows)))
        records = self.records_for_manifest(manifest)
        records[0] = record("INV-RUN-F000", "RETRY", None, jib="1234567000000", reason="RATE_UNAVAILABLE")
        report = self.run_initial(manifest, records)
        self.assertEqual({"RETRY": 1}, report["foreignConditionalOutcomes"])

    def test_strict_fx_failure(self):
        rows = default_rows()
        approval = "AUTO_APPROVED_IF_ENRICHMENT_HEALTHY_AND_RATE_POSITIVE"
        rows[0] = row(1, "INV-RUN-F000", "VALID_AUTO_FOREIGN", "true", "", "ACCEPTED", "VALID", approval, "EUR", "10.00")
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(rows)))
        records = self.records_for_manifest(manifest)
        report = self.run_initial(manifest, records, strict_fx=True)
        self.assertEqual({"APPROVED": 1}, report["foreignConditionalOutcomes"])
        records[0] = record("INV-RUN-F000", "RETRY", None, jib="1234567000000", reason="RATE_UNAVAILABLE")
        with self.assertRaises(verify_demo.VerificationFailure):
            self.run_initial(manifest, records, strict_fx=True)

    def test_exact_decimal_client_totals(self):
        records = [
            record("INV-RUN-A001", "APPROVED", "0.10", jib="1234567890123"),
            record("INV-RUN-A002", "APPROVED", "0.20", jib="1234567890123", updated="2026-06-24T11:00:00Z"),
        ]
        env = {"REST_BASE_URL": "http://example/api/"}
        summary = {"jib": "1234567890123", "totalBAM": "0.30", "count": 2, "lastInvoiceId": "INV-RUN-A002", "lastUpdated": "2026-06-24T11:00:00Z"}
        with mock.patch.object(verify_demo, "fetch_json", return_value=summary):
            checked = verify_demo.assert_client_summaries(env, records)
        self.assertEqual(Decimal("0.30"), Decimal(checked[0]["totalBAM"]))

    def test_partial_and_complete_final_phases(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        records = self.records_for_manifest(manifest)
        pending = [row.invoice_id for row in manifest.pending_intended_rows]
        for item in records:
            if item["invoiceId"] == pending[0]:
                item["status"] = "APPROVED"
                item["reason"] = "MANUAL_APPROVED"
            if item["invoiceId"] == pending[1]:
                item["status"] = "REJECTED"
                item["reason"] = "MANUAL_REJECTED: duplicate"
            if item["invoiceId"] in pending[2:]:
                item["status"] = "PENDING_APPROVAL"
        args = self.args(allow_pending=True)
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload(
                        [record(invoice_id, "PENDING_APPROVAL", "150.00") for invoice_id in pending[2:]],
                        manifest,
                    ),
                ):
            partial = verify_demo.assert_final(env, manifest, args)
        self.assertEqual(1, partial["manualApprovals"])
        self.assertEqual(23, partial["currentRunPendingUnique"])
        self.assertEqual({"APPROVED": 56, "PENDING_APPROVAL": 23, "REJECTED": 21}, partial["statusCounts"])
        args = self.args(allow_pending=False)
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload(
                        [record(invoice_id, "PENDING_APPROVAL", "150.00") for invoice_id in pending[2:]],
                        manifest,
                    ),
                ):
            with self.assertRaises(verify_demo.VerificationFailure):
                verify_demo.assert_final(env, manifest, args)

    def test_manual_approval_and_rejection_detection(self):
        rows = default_rows()
        pending_foreign_id = "INV-RUN-P000"
        approval = "PENDING_APPROVAL_IF_ENRICHMENT_HEALTHY_AND_RATE_POSITIVE"
        rows[55] = row(56, pending_foreign_id, "VALID_PENDING_FOREIGN", "true", "", "ACCEPTED", "VALID", approval, "EUR", "150.00")
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(rows)))
        records = self.records_for_manifest(manifest)
        pending = [row.invoice_id for row in manifest.pending_intended_rows]
        self.assertIn(pending_foreign_id, pending)
        for item in records:
            if item["invoiceId"] == pending_foreign_id:
                item["status"] = "APPROVED"
                item["reason"] = "MANUAL_APPROVED"
            elif item["invoiceId"] in pending:
                item["status"] = "REJECTED"
                item["reason"] = "MANUAL_REJECTED: reason"
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload([], manifest),
                ):
            report = verify_demo.assert_final(env, manifest, self.args())
        self.assertEqual(1, report["manualApprovals"])
        self.assertGreater(report["manualRejections"], 0)

    def test_pending_filtered_endpoint_list_response(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        payload = [
            record("INV-RUN-P000", "PENDING_APPROVAL", "150.00"),
            record("INV-OTHER-P000", "PENDING_APPROVAL", "150.00"),
        ]
        env = {"REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "fetch_json", side_effect=[payload, payload]):
            snapshot = verify_demo.poll_pending_snapshot(env, manifest, 0.01, 0.01)
        self.assertEqual(2, snapshot.total_unique)
        self.assertEqual(1, snapshot.current_run_unique_count)
        self.assertEqual({"INV-OTHER-P000"}, snapshot.foreign_invoice_ids)

    def test_pending_filtered_endpoint_wrapped_response(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        invoice = record("INV-RUN-P000", "PENDING_APPROVAL", "150.00")
        env = {"REST_BASE_URL": "http://example/api/"}
        for field in ("invoices", "items", "data", "content"):
            with self.subTest(field=field):
                payload = {field: [invoice]}
                with mock.patch.object(verify_demo, "fetch_json", side_effect=[payload, payload]):
                    snapshot = verify_demo.poll_pending_snapshot(env, manifest, 0.01, 0.01)
                self.assertEqual({"INV-RUN-P000"}, snapshot.current_run_invoice_ids)

    def test_pending_filtered_endpoint_duplicate_rows(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        invoice = record("INV-RUN-P000", "PENDING_APPROVAL", "150.00")
        snapshot = verify_demo.pending_snapshot_from_payload([invoice, invoice], manifest)
        self.assertEqual(2, snapshot.total_rows)
        self.assertEqual(1, snapshot.total_unique)
        self.assertEqual({"INV-RUN-P000"}, snapshot.duplicate_invoice_ids)
        self.assertEqual(1, snapshot.current_run_unique_count)

    def test_final_passes_after_pending_manually_approved_or_rejected(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        records = self.records_for_manifest(manifest)
        pending = {row.invoice_id for row in manifest.pending_intended_rows}
        first = True
        for item in records:
            if item["invoiceId"] in pending:
                if first:
                    item["status"] = "APPROVED"
                    item["reason"] = "MANUAL_APPROVED"
                    first = False
                else:
                    item["status"] = "REJECTED"
                    item["reason"] = "MANUAL_REJECTED: reason"
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload([], manifest),
                ):
            report = verify_demo.assert_final(env, manifest, self.args())
        self.assertEqual(0, report["currentRunPendingUnique"])

    def test_allow_pending_accepts_current_run_pending_count(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        records = self.records_for_manifest(manifest)
        pending = [row.invoice_id for row in manifest.pending_intended_rows]
        for item in records:
            if item["invoiceId"] == pending[0]:
                item["status"] = "APPROVED"
                item["reason"] = "MANUAL_APPROVED"
            elif item["invoiceId"] == pending[1]:
                item["status"] = "REJECTED"
                item["reason"] = "MANUAL_REJECTED: reason"
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload(
                        [record(invoice_id, "PENDING_APPROVAL", "150.00") for invoice_id in pending[2:]],
                        manifest,
                    ),
                ):
            report = verify_demo.assert_final(env, manifest, self.args(allow_pending=True))
        self.assertEqual(23, report["currentRunPendingUnique"])

    def test_strict_final_requires_zero_current_run_pending(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        records = self.records_for_manifest(manifest)
        pending = [row.invoice_id for row in manifest.pending_intended_rows]
        for item in records:
            if item["invoiceId"] == pending[0]:
                item["status"] = "APPROVED"
                item["reason"] = "MANUAL_APPROVED"
            elif item["invoiceId"] == pending[1]:
                item["status"] = "REJECTED"
                item["reason"] = "MANUAL_REJECTED: reason"
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload(
                        [record(pending[2], "PENDING_APPROVAL", "150.00")],
                        manifest,
                    ),
                ):
            with self.assertRaises(verify_demo.VerificationFailure):
                verify_demo.assert_final(env, manifest, self.args())

    def test_final_uses_latest_filtered_pending_not_stale_full_records(self):
        manifest = verify_demo.read_manifest(self.write_manifest(manifest_text(default_rows())))
        records = self.records_for_manifest(manifest)
        pending = [row.invoice_id for row in manifest.pending_intended_rows]
        for item in records:
            if item["invoiceId"] == pending[0]:
                item["status"] = "APPROVED"
                item["reason"] = "MANUAL_APPROVED"
            elif item["invoiceId"] == pending[1]:
                item["status"] = "REJECTED"
                item["reason"] = "MANUAL_REJECTED: reason"
        env = {"GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-", "REST_BASE_URL": "http://example/api/"}
        with mock.patch.object(verify_demo, "poll_run_records", return_value=records), \
                mock.patch.object(verify_demo, "assert_client_summaries", return_value=[]), \
                mock.patch.object(verify_demo, "assert_stats", return_value={}), \
                mock.patch.object(
                    verify_demo,
                    "poll_pending_snapshot",
                    return_value=verify_demo.pending_snapshot_from_payload([], manifest),
                ):
            report = verify_demo.assert_final(env, manifest, self.args())
        self.assertEqual(0, report["currentRunPendingUnique"])

    def test_json_report_output(self):
        path = self.tmp / "report.json"
        verify_demo.write_json_report(path, {"ok": True})
        self.assertEqual({"ok": True}, json.loads(path.read_text(encoding="utf-8")))

    def records_for_manifest(self, manifest):
        records = []
        for item in manifest.unique_rows:
            if item.scenario.startswith("INVALID_"):
                records.append(record(item.invoice_id, "REJECTED", None, validation_errors=["invalid"]))
            elif item.expected_approval_path == "PENDING_APPROVAL":
                records.append(record(item.invoice_id, "PENDING_APPROVAL", "150.00"))
            else:
                records.append(record(item.invoice_id, "APPROVED", "100.00"))
        return records

    def run_initial(self, manifest, records, strict_fx=False):
        env = {
            "GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-",
            "REST_BASE_URL": "http://example/api/",
            "INBOX_DIR": str(self.tmp / "inbox"),
            "PROCESSED_DIR": str(self.tmp / "processed"),
        }
        args = self.args(strict_fx=strict_fx)
        with mock.patch.object(verify_demo, "assert_watcher_files"), \
                mock.patch.object(verify_demo, "poll_run_records", return_value=records):
            return verify_demo.assert_initial(env, manifest, args)

    def file_env(self):
        return {
            "GENERATOR_INVOICE_ID_PREFIX": "INV-RUN-",
            "REST_BASE_URL": "http://example/api/",
            "INBOX_DIR": str(self.tmp / "inbox"),
            "PROCESSED_DIR": str(self.tmp / "processed"),
        }

    def write_watcher_files(self, processed, inbox):
        inbox_dir = self.tmp / "inbox"
        processed_dir = self.tmp / "processed"
        inbox_dir.mkdir(exist_ok=True)
        processed_dir.mkdir(exist_ok=True)
        for file_name in processed:
            (processed_dir / file_name).write_text("<invoice />\n", encoding="utf-8")
        for file_name in inbox:
            (inbox_dir / file_name).write_text("<invoice />\n", encoding="utf-8")

    def args(self, strict_fx=False, allow_pending=False):
        return argparse_namespace(
            timeout_seconds=0.01,
            poll_interval_seconds=0.01,
            strict_fx=strict_fx,
            allow_pending=allow_pending,
        )


def argparse_namespace(**values):
    class Args:
        pass
    args = Args()
    for key, value in values.items():
        setattr(args, key, value)
    return args


if __name__ == "__main__":
    unittest.main()
