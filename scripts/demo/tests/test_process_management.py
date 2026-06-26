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


class DemoProcessManagementTest(unittest.TestCase):
    def setUp(self):
        self.tmp_ctx = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmp_ctx.name)
        self.pid_dir = self.tmp / "pids"
        self.log_dir = self.tmp / "logs"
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

    def run_bash(self, script, env=None, path=None):
        full_env = os.environ.copy()
        full_env.update(
            {
                "PID_DIR": str(self.pid_dir),
                "DEMO_LOG_DIR": str(self.log_dir),
                "RUNTIME_ROOT": str(self.tmp),
                "DEMO_RABBITMQ_VHOST": "/invoice-processing",
            }
        )
        if env:
            full_env.update(env)
        if path:
            full_env["PATH"] = path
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

    def test_maven_exec_aggregator_command_is_owned(self):
        process = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.codehaus.plexus.classworlds.launcher.Launcher "
            "-pl aggregator-service exec:java"
        )
        result = self.run_bash(
            self.common_prelude()
            + f"""
            pid_matches_service {process.pid} aggregator
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_aggregator_main_marker_is_owned(self):
        process = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.unibl.etf.invoice.aggregator.AggregatorApplication"
        )
        result = self.run_bash(
            self.common_prelude()
            + f"""
            pid_matches_service {process.pid} aggregator
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_unrelated_java_process_is_rejected(self):
        process = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.example.UnrelatedApplication"
        )
        result = self.run_bash(
            self.common_prelude()
            + f"""
            if pid_matches_service {process.pid} aggregator; then
              exit 1
            fi
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_dead_pid_file_is_stale(self):
        (self.pid_dir / "aggregator.pid").write_text("99999999\n", encoding="utf-8")
        result = self.run_bash(
            self.common_prelude()
            + """
            service_runtime_state aggregator
            """
        )
        self.assertEqual("stale 99999999", result.stdout.strip())

    def test_log_readiness_marker_passes_for_live_owned_pid(self):
        process = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.codehaus.plexus.classworlds.launcher.Launcher "
            "-pl aggregator-service exec:java"
        )
        (self.pid_dir / "aggregator.pid").write_text(f"{process.pid}\n", encoding="utf-8")
        (self.log_dir / "aggregator.log").write_text(
            "Aggregator service startup completed\n",
            encoding="utf-8",
        )
        result = self.run_bash(
            self.common_prelude()
            + """
            wait_for_log aggregator 'Aggregator service startup completed' 1
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_live_pid_without_readiness_marker_does_not_pass(self):
        process = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.codehaus.plexus.classworlds.launcher.Launcher "
            "-pl aggregator-service exec:java"
        )
        (self.pid_dir / "aggregator.pid").write_text(f"{process.pid}\n", encoding="utf-8")
        (self.log_dir / "aggregator.log").write_text("starting\n", encoding="utf-8")
        result = self.run_bash(
            self.common_prelude()
            + """
            if wait_for_log aggregator 'Aggregator service startup completed' 1; then
              exit 1
            fi
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_stop_refuses_unrelated_recorded_pid(self):
        process = self.start_fake_process(
            "java -Dmaven.multiModuleProjectDirectory="
            f"{REPO_ROOT} org.example.UnrelatedApplication"
        )
        (self.pid_dir / "monitor.pid").write_text(f"{process.pid}\n", encoding="utf-8")
        result = self.run_bash(
            self.common_prelude()
            + f"""
            if stop_service monitor 1; then
              exit 1
            fi
            kill -0 {process.pid}
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_metadata_contains_no_credentials(self):
        secret = "metadata-secret-password"
        result = self.run_bash(
            self.common_prelude()
            + """
            export RABBITMQ_PASSWORD=metadata-secret-password
            write_service_metadata aggregator aggregator-service 12345
            cat "$(service_metadata_file aggregator)"
            """,
            env={"RABBITMQ_PASSWORD": secret},
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("service=aggregator", result.stdout)
        self.assertIn("module=aggregator-service", result.stdout)
        self.assertNotIn(secret, result.stdout + result.stderr)

    def test_rabbitmq_metrics_suppresses_cli_usage_on_failure(self):
        bin_dir = self.tmp / "bin"
        bin_dir.mkdir()
        rabbitmqctl = bin_dir / "rabbitmqctl"
        rabbitmqctl.write_text(
            """\
            #!/usr/bin/env bash
            printf 'Usage: rabbitmqctl very noisy help\\n'
            printf 'more usage on stderr\\n' >&2
            exit 64
            """,
            encoding="utf-8",
        )
        rabbitmqctl.chmod(rabbitmqctl.stat().st_mode | stat.S_IXUSR)
        result = self.run_bash(
            self.common_prelude()
            + """
            rabbitmq_queue_metrics || true
            """,
            path=f"{bin_dir}:{os.environ['PATH']}",
        )
        combined = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined)
        self.assertIn("queue metrics unavailable", combined)
        self.assertNotIn("Usage: rabbitmqctl", combined)
