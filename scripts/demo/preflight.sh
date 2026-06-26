#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

WITH_GUIS=false

usage() {
  printf 'Usage: %s [--with-guis]\n' "$0"
}

parse_args() {
  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --with-guis) WITH_GUIS=true ;;
      -h|--help) usage; exit 0 ;;
      *) die "Unknown argument: $1" ;;
    esac
    shift
  done
}

check_java() {
  require_command java
  local version
  version="$(java -version 2>&1 | awk -F '"' '/version/ {print $2; exit}')"
  [[ "$version" == 21* ]] || die "Java 21 is required; found ${version:-unknown}"
  log "Java version: $version"
}

check_maven_wrapper() {
  [[ -x "${REPO_ROOT}/mvnw" ]] || die "Maven wrapper is missing or not executable: ${REPO_ROOT}/mvnw"
}

check_python() {
  require_command python3
  python3 - <<'PY'
import sys
if sys.version_info < (3, 10):
    raise SystemExit("Python 3.10 or newer is recommended for demo scripts")
PY
}

check_port_free() {
  local name="$1"
  local host="$2"
  local port="$3"
  python3 - "$host" "$port" <<'PY'
import socket
import sys
host, port = sys.argv[1], int(sys.argv[2])
with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
    sock.settimeout(1)
    result = sock.connect_ex((host, port))
    if result == 0:
        sys.exit(1)
PY
  local status=$?
  [[ "$status" -eq 0 ]] || die "${name} port is already in use: ${host}:${port}"
}

check_tcp_reachable() {
  local name="$1"
  local host="$2"
  local port="$3"
  if ! python3 - "$host" "$port" <<'PY'
import socket
import sys
host, port = sys.argv[1], int(sys.argv[2])
try:
    with socket.create_connection((host, port), timeout=3):
        pass
except OSError as exc:
    raise SystemExit(str(exc))
PY
  then
    die "${name} is not reachable at ${host}:${port}"
  fi
}

check_redis() {
  local redis_host="${REDIS_HOST:-127.0.0.1}"
  local redis_port="${REDIS_PORT:-6379}"
  check_tcp_reachable "Redis" "$redis_host" "$redis_port"
  log "Redis TCP reachable at ${redis_host}:${redis_port}; selected database ${DEMO_REDIS_DATABASE}"
}

check_rabbitmq_auth() {
  local host="${RABBITMQ_HOST:-127.0.0.1}"
  local port="${RABBITMQ_PORT:-5672}"
  local user="${RABBITMQ_USERNAME:-invoice_app}"
  require_rabbitmq_password
  check_tcp_reachable "RabbitMQ" "$host" "$port"
  log "RabbitMQ TCP reachable at ${host}:${port}"

  if ! rabbitmqctl_available; then
    warn "RabbitMQ CLI unavailable; rabbitmqctl not found"
    warn "RabbitMQ credential and vhost validation is deferred to the actual Java service startup"
    return 0
  fi
  if ! rabbitmq_broker_is_local "$host"; then
    warn "RabbitMQ broker ${host}:${port} is not local to rabbitmqctl; credential validation is deferred to the Java services"
    return 0
  fi
  if ! rabbitmqctl_verify_usable; then
    warn "${RABBITMQCTL_LAST_CLASSIFICATION}; local CLI authentication verification was skipped"
    local stderr_detail
    stderr_detail="$(rabbitmqctl_sanitized_stderr | sed '/^[[:space:]]*$/d' | head -n 1)"
    if [[ -n "$stderr_detail" ]]; then
      warn "rabbitmqctl status: ${stderr_detail}"
    fi
    warn 'Manual verification, if needed: sudo rabbitmqctl authenticate_user <username> "$RABBITMQ_PASSWORD"'
    warn "Final RabbitMQ credential and vhost validation is deferred to the actual Java service startup"
    return 0
  fi

  if ! rabbitmqctl_authenticate_user "$user"; then
    if [[ "$RABBITMQCTL_LAST_CLASSIFICATION" == "RabbitMQ credentials rejected" ]]; then
      die "RabbitMQ authentication failed for user ${user}"
    fi
    die "${RABBITMQCTL_LAST_CLASSIFICATION}; RabbitMQ credential validation did not complete for user ${user}"
  fi
  if ! rabbitmq_vhost_exists "$DEMO_RABBITMQ_VHOST"; then
    if [[ "$RABBITMQCTL_LAST_CLASSIFICATION" == RabbitMQ\ CLI* || "$RABBITMQCTL_LAST_CLASSIFICATION" == "RabbitMQ node unavailable to CLI" ]]; then
      die "${RABBITMQCTL_LAST_CLASSIFICATION}; RabbitMQ vhost validation did not complete for ${DEMO_RABBITMQ_VHOST}"
    fi
    die "RabbitMQ vhost does not exist: ${DEMO_RABBITMQ_VHOST}"
  fi
  if ! rabbitmq_user_has_vhost_permissions "$user" "$DEMO_RABBITMQ_VHOST"; then
    if [[ "$RABBITMQCTL_LAST_CLASSIFICATION" == RabbitMQ\ CLI* || "$RABBITMQCTL_LAST_CLASSIFICATION" == "RabbitMQ node unavailable to CLI" ]]; then
      die "${RABBITMQCTL_LAST_CLASSIFICATION}; RabbitMQ permission validation did not complete for user ${user}"
    fi
    die "RabbitMQ user ${user} has no permissions for vhost ${DEMO_RABBITMQ_VHOST}"
  fi
  log "RabbitMQ authentication, vhost and permissions verified for user ${user} at ${host}:${port}"
}

check_gui_environment() {
  if [[ "$WITH_GUIS" == true && -z "${DISPLAY:-}" && -z "${WAYLAND_DISPLAY:-}" ]]; then
    die "No graphical environment detected. Set DISPLAY or WAYLAND_DISPLAY; WSL usually requires WSLg or X11."
  fi
}

check_tools() {
  require_command awk
  require_command find
  require_command sed
  if ! rabbitmqctl_available; then
    warn "rabbitmqctl not found; queue metrics will be reduced"
  fi
  if ! command -v shellcheck >/dev/null 2>&1; then
    warn "shellcheck not found; optional shell linting is unavailable"
  fi
}

main() {
  parse_args "$@"
  init_run create
  assert_under_demo_base "$RUNTIME_ROOT"
  check_java
  check_maven_wrapper
  check_python
  check_tools
  [[ "$DEMO_REDIS_DATABASE" =~ ^[0-9]+$ ]] || die "DEMO_REDIS_DATABASE must be numeric"
  check_port_free "REST API" "$REST_HOST" "$REST_PORT"
  check_port_free "Parser TCP" "$PARSER_HOST" "$PARSER_PORT"
  check_port_free "Validator RMI" "$RMI_HOST" "$RMI_PORT"
  check_redis
  check_rabbitmq_auth
  check_gui_environment
  log "Preflight passed for run ${DEMO_RUN_ID}"
  log "Run environment: ${RUN_ENV}"
}

main "$@"
