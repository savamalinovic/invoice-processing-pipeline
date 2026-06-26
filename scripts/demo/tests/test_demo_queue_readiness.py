import os
import shlex
import stat
import subprocess
import tempfile
import textwrap
import time
import unittest
from pathlib import Path


REPO_ROOT = Path(__file__).resolve().parents[3]
COMMON_SH = REPO_ROOT / "scripts" / "demo" / "common.sh"
GENERATE_SH = REPO_ROOT / "scripts" / "demo" / "generate.sh"


class DemoQueueReadinessTest(unittest.TestCase):
    def setUp(self):
        self.tmp_ctx = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmp_ctx.name)
        self.bin_dir = self.tmp / "bin"
        self.pid_dir = self.tmp / "pids"
        self.log_dir = self.tmp / "logs"
        self.bin_dir.mkdir()
        self.pid_dir.mkdir()
        self.log_dir.mkdir()
        self.processes = []

    def tearDown(self):
        for process in self.processes:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=2)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=2)
        self.tmp_ctx.cleanup()

    def write_rabbitmqctl(self, script):
        path = self.bin_dir / "rabbitmqctl"
        path.write_text(textwrap.dedent(script), encoding="utf-8")
        path.chmod(path.stat().st_mode | stat.S_IXUSR)
        return path

    def run_bash(self, script, env=None, include_fake_bin=True):
        full_env = os.environ.copy()
        full_env.update(
            {
                "PID_DIR": str(self.pid_dir),
                "DEMO_LOG_DIR": str(self.log_dir),
                "RUNTIME_ROOT": str(self.tmp),
                "DEMO_RABBITMQ_VHOST": "/invoice-processing",
            }
        )
        if include_fake_bin:
            full_env["PATH"] = f"{self.bin_dir}:/usr/bin:/bin"
        if env:
            full_env.update(env)
        return subprocess.run(
            ["bash", "-c", textwrap.dedent(script)],
            cwd=REPO_ROOT,
            env=full_env,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )

    def common_prelude(self):
        return f"""
        set -Eeuo pipefail
        source {shlex.quote(str(COMMON_SH))}
        PID_DIR={shlex.quote(str(self.pid_dir))}
        DEMO_LOG_DIR={shlex.quote(str(self.log_dir))}
        RUNTIME_ROOT={shlex.quote(str(self.tmp))}
        DEMO_RABBITMQ_VHOST=/invoice-processing
        """

    def generate_prelude(self):
        return f"""
        set -Eeuo pipefail
        source {shlex.quote(str(GENERATE_SH))}
        PID_DIR={shlex.quote(str(self.pid_dir))}
        DEMO_LOG_DIR={shlex.quote(str(self.log_dir))}
        RUNTIME_ROOT={shlex.quote(str(self.tmp))}
        DEMO_RABBITMQ_VHOST=/invoice-processing
        WITHOUT_GUIS=false
        """

    def start_fake_process(self, argv0):
        process = subprocess.Popen(
            ["bash", "-c", f"exec -a {shlex.quote(argv0)} sleep 120"],
            cwd=REPO_ROOT,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        self.processes.append(process)
        deadline = time.time() + 2
        while time.time() < deadline:
            if process.poll() is not None:
                self.fail(f"fake process exited early: {process.returncode}")
            try:
                cmdline = Path(f"/proc/{process.pid}/cmdline").read_bytes().replace(b"\0", b" ")
                if argv0.encode("utf-8") in cmdline:
                    return process
            except FileNotFoundError:
                pass
            time.sleep(0.05)
        return process

    def write_valid_gui_runtime(self):
        approval = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.codehaus.plexus.classworlds.launcher.Launcher "
            "-pl approval-client javafx:run"
        )
        monitor = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.codehaus.plexus.classworlds.launcher.Launcher "
            "-pl monitor-client javafx:run"
        )
        (self.pid_dir / "approval-client.pid").write_text(f"{approval.pid}\n", encoding="utf-8")
        (self.pid_dir / "monitor.pid").write_text(f"{monitor.pid}\n", encoding="utf-8")
        (self.log_dir / "approval-client.log").write_text(
            "\n".join(
                [
                    "RabbitMQ approval-client topology declared exchange=x.pending queue=q.approval-client.pending routingKey=invoices.pending_approval",
                    "Approval client backend startup completed",
                ]
            )
            + "\n",
            encoding="utf-8",
        )
        (self.log_dir / "monitor.log").write_text(
            "Monitor multicast receiver thread started group=239.0.0.1 port=4446\n",
            encoding="utf-8",
        )
        return approval, monitor

    def test_queue_state_present_when_exact_queue_found(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            if [[ "$*" == "-q -p /invoice-processing list_queues name" ]]; then
              printf 'q.approval-client.pending\\nq.approval-client.pending.extra\\n'
              exit 0
            fi
            exit 64
            """
        )
        result = self.run_bash(
            self.common_prelude()
            + """
            rabbitmq_queue_state q.approval-client.pending
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("PRESENT", result.stdout.strip())

    def test_queue_state_absent_when_usable_cli_does_not_return_exact_queue(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            if [[ "$*" == "-q -p /invoice-processing list_queues name" ]]; then
              printf 'q.approval-client.pending.extra\\nq.other\\n'
              exit 0
            fi
            exit 64
            """
        )
        result = self.run_bash(
            self.common_prelude()
            + """
            rabbitmq_queue_state q.approval-client.pending
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("ABSENT", result.stdout.strip())

    def test_queue_state_unknown_when_cli_unavailable(self):
        result = self.run_bash(
            self.common_prelude()
            + """
            rabbitmq_queue_state q.approval-client.pending
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("UNKNOWN", result.stdout.strip())

    def test_queue_state_unknown_for_cookie_permission_failure(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            printf 'Error: unable to read Erlang cookie: permission denied\\n' >&2
            exit 69
            """
        )
        result = self.run_bash(
            self.common_prelude()
            + """
            rabbitmq_queue_state q.approval-client.pending
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("UNKNOWN", result.stdout.strip())

    def test_queue_state_warning_suppresses_full_cli_help(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            printf 'Usage: rabbitmqctl very noisy help\\n'
            printf 'more help text\\n' >&2
            exit 64
            """
        )
        result = self.run_bash(
            self.common_prelude()
            + """
            state="$(rabbitmq_queue_state q.approval-client.pending)"
            if [[ "$state" != UNKNOWN ]]; then
              exit 1
            fi
            rabbitmq_warn_queue_unknown_once "queue inspection unavailable"
            """
        )
        combined = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined)
        self.assertIn("queue inspection unavailable", combined)
        self.assertNotIn("Usage: rabbitmqctl", combined)
        self.assertNotIn("more help text", combined)

    def test_generation_readiness_passes_on_unknown_with_valid_process_and_logs(self):
        self.write_valid_gui_runtime()
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            printf 'Error: unable to connect to node rabbit@localhost\\n' >&2
            exit 69
            """
        )
        result = self.run_bash(
            self.generate_prelude()
            + """
            require_guis_ready
            """
        )
        combined = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined)
        self.assertIn("using Approval Client process/log evidence", combined)
        self.assertNotIn("broker-verified", combined)

    def test_generation_readiness_fails_on_absent_queue(self):
        self.write_valid_gui_runtime()
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            if [[ "$*" == "-q -p /invoice-processing list_queues name" ]]; then
              printf 'q.other\\n'
              exit 0
            fi
            exit 64
            """
        )
        result = self.run_bash(
            self.generate_prelude()
            + """
            require_guis_ready
            """
        )
        self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("q.approval-client.pending does not exist", result.stderr)

    def test_generation_readiness_fails_when_approval_process_is_dead(self):
        _, monitor = self.write_valid_gui_runtime()
        for process in list(self.processes):
            if process.pid != monitor.pid:
                process.terminate()
                process.wait(timeout=2)
        result = self.run_bash(
            self.generate_prelude()
            + """
            require_guis_ready
            """
        )
        self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("Approval Client is not running from the current demo run", result.stderr)

    def test_generation_readiness_fails_without_approval_startup_evidence(self):
        self.write_valid_gui_runtime()
        (self.log_dir / "approval-client.log").write_text("Approval client backend startup beginning\n", encoding="utf-8")
        result = self.run_bash(
            self.generate_prelude()
            + """
            require_guis_ready
            """
        )
        self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("Approval Client startup evidence is incomplete", result.stderr)

    def test_generation_readiness_diagnostics_do_not_expose_secret(self):
        secret = "queue-secret-password"
        self.write_valid_gui_runtime()
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            printf 'Usage: rabbitmqctl noisy help with %s\\n' "$RABBITMQ_PASSWORD"
            printf 'cookie failure containing %s\\n' "$RABBITMQ_PASSWORD" >&2
            exit 69
            """
        )
        result = self.run_bash(
            self.generate_prelude()
            + """
            require_guis_ready
            """,
            env={"RABBITMQ_PASSWORD": secret},
        )
        combined = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined)
        self.assertNotIn(secret, combined)
        self.assertNotIn("Usage: rabbitmqctl", combined)


if __name__ == "__main__":
    unittest.main()
