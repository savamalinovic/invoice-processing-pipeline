import os
import shutil
import socket
import socketserver
import stat
import subprocess
import tempfile
import threading
import textwrap
import unittest
import uuid
from pathlib import Path


REPO_ROOT = Path(__file__).resolve().parents[3]
COMMON_SH = REPO_ROOT / "scripts" / "demo" / "common.sh"
PREFLIGHT_SH = REPO_ROOT / "scripts" / "demo" / "preflight.sh"


class _TcpHandler(socketserver.BaseRequestHandler):
    def handle(self):
        return


class _TcpServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = True


class RabbitMqPreflightHelperTest(unittest.TestCase):
    def setUp(self):
        self.tmp_ctx = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmp_ctx.name)
        self.bin_dir = self.tmp / "bin"
        self.bin_dir.mkdir()
        self.run_ids = []
        self.current_run_file = REPO_ROOT / ".run" / "demo" / "current-run"
        if self.current_run_file.exists():
            self.original_current_run = self.current_run_file.read_text(encoding="utf-8")
        else:
            self.original_current_run = None

    def tearDown(self):
        for run_id in self.run_ids:
            shutil.rmtree(REPO_ROOT / ".run" / "demo" / run_id, ignore_errors=True)
        if self.original_current_run is None:
            self.current_run_file.unlink(missing_ok=True)
        else:
            self.current_run_file.parent.mkdir(parents=True, exist_ok=True)
            self.current_run_file.write_text(self.original_current_run, encoding="utf-8")
        self.tmp_ctx.cleanup()

    def write_rabbitmqctl(self, script):
        path = self.bin_dir / "rabbitmqctl"
        path.write_text(textwrap.dedent(script), encoding="utf-8")
        path.chmod(path.stat().st_mode | stat.S_IXUSR)
        return path

    def write_java(self):
        path = self.bin_dir / "java"
        path.write_text(
            """\
            #!/usr/bin/env bash
            printf 'openjdk version "21.0.0"\\n' >&2
            """,
            encoding="utf-8",
        )
        path.chmod(path.stat().st_mode | stat.S_IXUSR)
        return path

    def run_bash(self, script, env=None, path=None):
        full_env = os.environ.copy()
        full_env["PATH"] = path or f"{self.bin_dir}:{full_env['PATH']}"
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

    def start_tcp_server(self):
        server = _TcpServer(("127.0.0.1", 0), _TcpHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server

    def free_port(self):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
            sock.bind(("127.0.0.1", 0))
            return str(sock.getsockname()[1])

    def run_preflight(self, env=None, path=None):
        self.write_java()
        redis = self.start_tcp_server()
        rabbitmq = self.start_tcp_server()
        run_id = f"test-rabbitmq-{uuid.uuid4().hex[:12]}"
        self.run_ids.append(run_id)
        full_env = {
            "DEMO_RUN_ID": run_id,
            "RABBITMQ_PASSWORD": "test-secret-password",
            "RABBITMQ_USERNAME": "invoice_app",
            "RABBITMQ_HOST": "127.0.0.1",
            "RABBITMQ_PORT": str(rabbitmq.server_address[1]),
            "REDIS_HOST": "127.0.0.1",
            "REDIS_PORT": str(redis.server_address[1]),
            "REST_PORT": self.free_port(),
            "PARSER_PORT": self.free_port(),
            "RMI_PORT": self.free_port(),
        }
        if env:
            full_env.update(env)
        return self.run_bash(
            f"""
            set -Eeuo pipefail
            {PREFLIGHT_SH}
            """,
            env=full_env,
            path=path,
        )

    def test_local_broker_detection(self):
        result = self.run_bash(
            f"""
            set -Eeuo pipefail
            source {COMMON_SH}
            rabbitmq_broker_is_local 127.0.0.1
            rabbitmq_broker_is_local localhost
            if rabbitmq_broker_is_local 203.0.113.10; then
              exit 1
            fi
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_rabbitmqctl_vhost_and_permission_checks(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            set -Eeuo pipefail
            if [[ "$*" == "-q list_vhosts name" ]]; then
              printf '/\\n/invoice-processing\\n'
              exit 0
            fi
            if [[ "$*" == "-q list_user_permissions invoice_app" ]]; then
              printf '/invoice-processing\\t.*\\t.*\\t.*\\n'
              exit 0
            fi
            exit 64
            """
        )
        result = self.run_bash(
            f"""
            set -Eeuo pipefail
            source {COMMON_SH}
            rabbitmq_vhost_exists /invoice-processing
            rabbitmq_user_has_vhost_permissions invoice_app /invoice-processing
            if rabbitmq_vhost_exists /missing; then
              exit 1
            fi
            """
        )
        self.assertEqual(0, result.returncode, result.stderr)

    def test_authenticate_user_hides_password_from_xtrace_and_restores_it(self):
        args_file = self.tmp / "rabbitmqctl-args.txt"
        password = "secret-password-value"
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            set -Eeuo pipefail
            printf '%s\\n' "$*" > "$RABBITMQCTL_ARGS_FILE"
            """
        )
        result = self.run_bash(
            f"""
            set -Eeuo pipefail
            source {COMMON_SH}
            export RABBITMQ_PASSWORD={password!r}
            export RABBITMQCTL_ARGS_FILE={str(args_file)!r}
            set -x
            rabbitmqctl_authenticate_user invoice_app
            echo after-auth
            set +x
            """,
            env={"RABBITMQCTL_ARGS_FILE": str(args_file)},
        )
        combined_output = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertNotIn(password, combined_output)
        self.assertIn("+ echo after-auth", result.stderr)
        self.assertEqual(f"-q authenticate_user invoice_app {password}", args_file.read_text(encoding="utf-8").strip())

    def test_preflight_tcp_succeeds_and_rabbitmqctl_absent(self):
        result = self.run_preflight(path=f"{self.bin_dir}:/usr/bin:/bin")
        combined_output = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined_output)
        self.assertIn("RabbitMQ TCP reachable at 127.0.0.1:", combined_output)
        self.assertIn("RabbitMQ CLI unavailable", combined_output)
        self.assertIn("deferred to the actual Java service startup", combined_output)
        self.assertNotIn("test-secret-password", combined_output)

    def test_preflight_tcp_succeeds_and_rabbitmqctl_not_usable(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            set -Eeuo pipefail
            if [[ "$*" == "-q status" ]]; then
              printf 'Error: unable to connect to node rabbit@localhost\\n' >&2
              exit 69
            fi
            exit 64
            """
        )
        result = self.run_preflight(path=f"{self.bin_dir}:/usr/bin:/bin")
        combined_output = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined_output)
        self.assertIn("RabbitMQ TCP reachable at 127.0.0.1:", combined_output)
        self.assertIn("RabbitMQ node unavailable to CLI", combined_output)
        self.assertIn('sudo rabbitmqctl authenticate_user <username> "$RABBITMQ_PASSWORD"', combined_output)
        self.assertIn("deferred to the actual Java service startup", combined_output)
        self.assertNotIn("test-secret-password", combined_output)

    def test_preflight_authenticate_user_succeeds(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            set -Eeuo pipefail
            if [[ "$*" == "-q status" ]]; then
              exit 0
            fi
            if [[ "$1" == "-q" && "$2" == "authenticate_user" ]]; then
              exit 0
            fi
            if [[ "$*" == "-q list_vhosts name" ]]; then
              printf '/\\n/invoice-processing\\n'
              exit 0
            fi
            if [[ "$*" == "-q list_user_permissions invoice_app" ]]; then
              printf '/invoice-processing\\t.*\\t.*\\t.*\\n'
              exit 0
            fi
            exit 64
            """
        )
        result = self.run_preflight(path=f"{self.bin_dir}:/usr/bin:/bin")
        combined_output = result.stdout + result.stderr
        self.assertEqual(0, result.returncode, combined_output)
        self.assertIn("RabbitMQ authentication, vhost and permissions verified", combined_output)
        self.assertNotIn("test-secret-password", combined_output)

    def test_preflight_authenticate_user_rejects_credentials(self):
        self.write_rabbitmqctl(
            """\
            #!/usr/bin/env bash
            set -Eeuo pipefail
            if [[ "$*" == "-q status" ]]; then
              exit 0
            fi
            if [[ "$1" == "-q" && "$2" == "authenticate_user" ]]; then
              printf 'Error: failed to authenticate user "invoice_app"\\n' >&2
              exit 70
            fi
            exit 64
            """
        )
        result = self.run_preflight(path=f"{self.bin_dir}:/usr/bin:/bin")
        combined_output = result.stdout + result.stderr
        self.assertNotEqual(0, result.returncode, combined_output)
        self.assertIn("RabbitMQ authentication failed for user invoice_app", combined_output)
        self.assertNotIn("test-secret-password", combined_output)


if __name__ == "__main__":
    unittest.main()
