#!/usr/bin/env bash
set -Eeuo pipefail

DEMO_SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
REPO_ROOT="$(cd -- "${DEMO_SCRIPT_DIR}/../.." && pwd -P)"
DEMO_BASE_DIR="${REPO_ROOT}/.run/demo"
DEMO_CURRENT_FILE="${DEMO_BASE_DIR}/current-run"

SERVICE_NAMES=(
  "aggregator"
  "rest-api"
  "approval-service"
  "enrichment"
  "validator"
  "parser"
  "watcher"
  "approval-client"
  "monitor"
)

service_module() {
  case "$1" in
    aggregator) printf '%s\n' "aggregator-service" ;;
    rest-api) printf '%s\n' "rest-api-service" ;;
    approval-service) printf '%s\n' "approval-service" ;;
    enrichment) printf '%s\n' "enrichment-service" ;;
    validator) printf '%s\n' "validator-service" ;;
    parser) printf '%s\n' "parser-service" ;;
    watcher) printf '%s\n' "watcher-service" ;;
    approval-client) printf '%s\n' "approval-client" ;;
    monitor) printf '%s\n' "monitor-client" ;;
    *) return 1 ;;
  esac
}

service_label() {
  case "$1" in
    aggregator) printf '%s\n' "Aggregator" ;;
    rest-api) printf '%s\n' "REST API" ;;
    approval-service) printf '%s\n' "Approval Service" ;;
    enrichment) printf '%s\n' "Enrichment Service" ;;
    validator) printf '%s\n' "Validator Service" ;;
    parser) printf '%s\n' "Parser Service" ;;
    watcher) printf '%s\n' "Watcher Service" ;;
    approval-client) printf '%s\n' "Approval Client" ;;
    monitor) printf '%s\n' "Monitor Client" ;;
    *) return 1 ;;
  esac
}

log() {
  printf '[demo] %s\n' "$*"
}

warn() {
  printf '[demo] WARN: %s\n' "$*" >&2
}

die() {
  printf '[demo] ERROR: %s\n' "$*" >&2
  exit 1
}

require_command() {
  command -v "$1" >/dev/null 2>&1 || die "Required command not found: $1"
}

validate_run_id() {
  local value="$1"
  [[ -n "$value" ]] || die "DEMO_RUN_ID must not be empty"
  [[ "${#value}" -le 40 ]] || die "DEMO_RUN_ID must be at most 40 characters"
  [[ "$value" =~ ^[A-Za-z0-9_-]+$ ]] || die "DEMO_RUN_ID may contain only letters, digits, underscore and hyphen"
}

new_run_id() {
  date '+%Y%m%d-%H%M%S'
}

jib_prefix_for_run_id() {
  local run_id="$1"
  python3 - "$run_id" <<'PY'
import hashlib
import sys
value = int.from_bytes(hashlib.sha256(sys.argv[1].encode("utf-8")).digest()[:8], "big")
print(f"{value % 10_000_000:07d}")
PY
}

service_pid_file() {
  printf '%s/%s.pid\n' "$PID_DIR" "$1"
}

service_log_file() {
  printf '%s/%s.log\n' "$DEMO_LOG_DIR" "$1"
}

service_started_file() {
  printf '%s/%s.started\n' "$PID_DIR" "$1"
}

service_metadata_file() {
  printf '%s/%s.meta\n' "$PID_DIR" "$1"
}

service_main_marker() {
  case "$1" in
    aggregator) printf '%s\n' "org.unibl.etf.invoice.aggregator.AggregatorApplication" ;;
    rest-api) printf '%s\n' "org.unibl.etf.invoice.restapi.RestApiApplication" ;;
    approval-service) printf '%s\n' "org.unibl.etf.invoice.approval.ApprovalApplication" ;;
    enrichment) printf '%s\n' "org.unibl.etf.invoice.enrichment.EnrichmentApplication" ;;
    validator) printf '%s\n' "org.unibl.etf.invoice.validator.ValidatorApplication" ;;
    parser) printf '%s\n' "org.unibl.etf.invoice.parser.ParserApplication" ;;
    watcher) printf '%s\n' "org.unibl.etf.invoice.watcher.WatcherApplication" ;;
    approval-client) printf '%s\n' "org.unibl.etf.invoice.approvalclient.ApprovalClientApplication" ;;
    monitor) printf '%s\n' "org.unibl.etf.invoice.monitor.MonitorClientApplication" ;;
    *) return 1 ;;
  esac
}

service_expected_marker() {
  local service="$1"
  local module
  module="$(service_module "$service")"
  printf '%s\n' "-pl ${module}"
}

quote_env_value() {
  printf "%q" "$1"
}

write_run_env() {
  local tmp="${RUN_ENV}.tmp"
  {
    printf 'DEMO_RUN_ID=%q\n' "$DEMO_RUN_ID"
    printf 'RUNTIME_ROOT=%q\n' "$RUNTIME_ROOT"
    printf 'PID_DIR=%q\n' "$PID_DIR"
    printf 'DEMO_LOG_DIR=%q\n' "$DEMO_LOG_DIR"
    printf 'INVOICE_DIR=%q\n' "$INVOICE_DIR"
    printf 'INBOX_DIR=%q\n' "$INBOX_DIR"
    printf 'PROCESSED_DIR=%q\n' "$PROCESSED_DIR"
    printf 'STAGING_DIR=%q\n' "$STAGING_DIR"
    printf 'MANIFEST_DIR=%q\n' "$MANIFEST_DIR"
    printf 'MANIFEST_PATH=%q\n' "$MANIFEST_PATH"
    printf 'GENERATOR_INVOICE_ID_PREFIX=%q\n' "$GENERATOR_INVOICE_ID_PREFIX"
    printf 'GENERATOR_CLIENT_JIB_PREFIX=%q\n' "$GENERATOR_CLIENT_JIB_PREFIX"
    printf 'DEMO_REDIS_DATABASE=%q\n' "$DEMO_REDIS_DATABASE"
    printf 'DEMO_RABBITMQ_VHOST=%q\n' "$DEMO_RABBITMQ_VHOST"
    printf 'REST_HOST=%q\n' "$REST_HOST"
    printf 'REST_PORT=%q\n' "$REST_PORT"
    printf 'REST_BASE_PATH=%q\n' "$REST_BASE_PATH"
    printf 'REST_BASE_URL=%q\n' "$REST_BASE_URL"
    printf 'PARSER_HOST=%q\n' "$PARSER_HOST"
    printf 'PARSER_PORT=%q\n' "$PARSER_PORT"
    printf 'RMI_HOST=%q\n' "$RMI_HOST"
    printf 'RMI_PORT=%q\n' "$RMI_PORT"
    printf 'RMI_SERVICE_NAME=%q\n' "$RMI_SERVICE_NAME"
    printf 'MULTICAST_GROUP=%q\n' "$MULTICAST_GROUP"
    printf 'MULTICAST_PORT=%q\n' "$MULTICAST_PORT"
    printf 'MULTICAST_NETWORK_INTERFACE=%q\n' "$MULTICAST_NETWORK_INTERFACE"
    printf 'DEMO_START_TIMESTAMP=%q\n' "$DEMO_START_TIMESTAMP"
    local service
    for service in "${SERVICE_NAMES[@]}"; do
      local key
      key="$(printf '%s' "$service" | tr '[:lower:]-' '[:upper:]_')"
      printf '%s_PID_FILE=%q\n' "$key" "$(service_pid_file "$service")"
      printf '%s_LOG_FILE=%q\n' "$key" "$(service_log_file "$service")"
    done
  } > "$tmp"
  mv -- "$tmp" "$RUN_ENV"
}

load_run_env_file() {
  local file="$1"
  [[ -f "$file" ]] || die "Run environment not found: $file"
  # shellcheck disable=SC1090
  source "$file"
}

init_run() {
  local mode="${1:-create}"
  mkdir -p -- "$DEMO_BASE_DIR"

  if [[ -n "${DEMO_RUN_ID:-}" ]]; then
    validate_run_id "$DEMO_RUN_ID"
  elif [[ -f "$DEMO_CURRENT_FILE" ]]; then
    DEMO_RUN_ID="$(<"$DEMO_CURRENT_FILE")"
    validate_run_id "$DEMO_RUN_ID"
  elif [[ "$mode" == "create" ]]; then
    DEMO_RUN_ID="$(new_run_id)"
  else
    die "No demo run selected. Run preflight/start-backend first or set DEMO_RUN_ID."
  fi

  validate_run_id "$DEMO_RUN_ID"

  RUNTIME_ROOT="${DEMO_BASE_DIR}/${DEMO_RUN_ID}"
  PID_DIR="${RUNTIME_ROOT}/pids"
  DEMO_LOG_DIR="${RUNTIME_ROOT}/logs"
  INVOICE_DIR="${RUNTIME_ROOT}/invoices"
  INBOX_DIR="${INVOICE_DIR}/inbox"
  PROCESSED_DIR="${INVOICE_DIR}/processed"
  STAGING_DIR="${INVOICE_DIR}/staging"
  MANIFEST_DIR="${RUNTIME_ROOT}/manifest"
  MANIFEST_PATH="${MANIFEST_DIR}/generated-invoices-manifest.csv"
  RUN_ENV="${RUNTIME_ROOT}/run.env"

  if [[ -f "$RUN_ENV" ]]; then
    load_run_env_file "$RUN_ENV"
  else
    if [[ "$mode" == "existing" ]]; then
      die "Run environment not found for existing run ${DEMO_RUN_ID}: ${RUN_ENV}"
    fi
    GENERATOR_INVOICE_ID_PREFIX="INV-DEMO-${DEMO_RUN_ID}-"
    GENERATOR_CLIENT_JIB_PREFIX="$(jib_prefix_for_run_id "$DEMO_RUN_ID")"
    DEMO_REDIS_DATABASE="${DEMO_REDIS_DATABASE:-15}"
    DEMO_RABBITMQ_VHOST="${DEMO_RABBITMQ_VHOST:-/invoice-processing}"
    REST_HOST="${REST_HOST:-127.0.0.1}"
    REST_PORT="${REST_PORT:-8080}"
    REST_BASE_PATH="${REST_BASE_PATH:-/api/}"
    REST_BASE_URL="http://${REST_HOST}:${REST_PORT}${REST_BASE_PATH}"
    PARSER_HOST="${PARSER_HOST:-127.0.0.1}"
    PARSER_PORT="${PARSER_PORT:-5000}"
    RMI_HOST="${RMI_HOST:-127.0.0.1}"
    RMI_PORT="${RMI_PORT:-1099}"
    RMI_SERVICE_NAME="${RMI_SERVICE_NAME:-InvoiceValidationService}"
    MULTICAST_GROUP="${MULTICAST_GROUP:-239.0.0.1}"
    MULTICAST_PORT="${MULTICAST_PORT:-4446}"
    MULTICAST_NETWORK_INTERFACE="${MULTICAST_NETWORK_INTERFACE:-}"
    DEMO_START_TIMESTAMP="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"

    mkdir -p -- "$PID_DIR" "$DEMO_LOG_DIR" "$INBOX_DIR" "$PROCESSED_DIR" "$STAGING_DIR" "$MANIFEST_DIR"
    write_run_env
  fi

  mkdir -p -- "$PID_DIR" "$DEMO_LOG_DIR" "$INBOX_DIR" "$PROCESSED_DIR" "$STAGING_DIR" "$MANIFEST_DIR"
  printf '%s\n' "$DEMO_RUN_ID" > "$DEMO_CURRENT_FILE"
}

assert_under_demo_base() {
  local target="$1"
  local resolved_base resolved_target
  resolved_base="$(cd -- "$DEMO_BASE_DIR" && pwd -P)"
  mkdir -p -- "$target"
  resolved_target="$(cd -- "$target" && pwd -P)"
  case "$resolved_target" in
    "$resolved_base"/*) ;;
    *) die "Refusing to operate outside ${resolved_base}: ${resolved_target}" ;;
  esac
}

is_pid_alive() {
  local pid="$1"
  [[ "$pid" =~ ^[0-9]+$ ]] && kill -0 "$pid" >/dev/null 2>&1
}

pid_command() {
  local pid="$1"
  if [[ -r "/proc/${pid}/cmdline" ]]; then
    tr '\0' ' ' < "/proc/${pid}/cmdline"
  else
    ps -p "$pid" -o args= 2>/dev/null || true
  fi
}

pid_cwd() {
  local pid="$1"
  if [[ -r "/proc/${pid}/cwd" || -L "/proc/${pid}/cwd" ]]; then
    readlink "/proc/${pid}/cwd" 2>/dev/null || true
  else
    pwdx "$pid" 2>/dev/null | sed -E 's/^[0-9]+:[[:space:]]*//' || true
  fi
}

command_has_repo_marker() {
  local command_line="$1"
  [[ "$command_line" == *"-Dmaven.multiModuleProjectDirectory=${REPO_ROOT}"* ||
    "$command_line" == *"${REPO_ROOT}/"* ||
    "$command_line" == *"${REPO_ROOT} "* ]]
}

cwd_is_repo_owned() {
  local cwd="$1"
  [[ -n "$cwd" ]] || return 1
  case "$cwd" in
    "$REPO_ROOT"|"$REPO_ROOT"/*) return 0 ;;
    *) return 1 ;;
  esac
}

command_is_maven_launcher() {
  local command_line="$1"
  [[ "$command_line" == *"/mvnw"* ||
    "$command_line" == *"apache-maven"* ||
    "$command_line" == *"org.codehaus.plexus.classworlds.launcher.Launcher"* ||
    "$command_line" == *"-Dmaven.home="* ]]
}

command_has_service_marker() {
  local command_line="$1"
  local service="$2"
  local module main_marker
  module="$(service_module "$service")"
  main_marker="$(service_main_marker "$service" || true)"

  [[ "$command_line" == *"-pl ${module}"* ]] && return 0
  [[ "$command_line" == *"-pl=${module}"* ]] && return 0
  [[ "$command_line" == *" ${module} "* ]] && return 0
  [[ -n "$main_marker" && "$command_line" == *"$main_marker"* ]] && return 0
  return 1
}

pid_matches_service() {
  local pid="$1"
  local service="$2"
  local command_line cwd main_marker

  is_pid_alive "$pid" || return 1
  command_line="$(pid_command "$pid")"
  [[ -n "$command_line" ]] || return 1
  command_has_service_marker "$command_line" "$service" || return 1

  cwd="$(pid_cwd "$pid")"
  cwd_is_repo_owned "$cwd" || command_has_repo_marker "$command_line" || return 1

  if command_is_maven_launcher "$command_line"; then
    return 0
  fi

  main_marker="$(service_main_marker "$service" || true)"
  [[ -n "$main_marker" && "$command_line" == *"java"* && "$command_line" == *"$main_marker"* ]]
}

safe_read_pid() {
  local file="$1"
  [[ -f "$file" ]] || return 1
  local pid
  pid="$(<"$file")"
  [[ "$pid" =~ ^[0-9]+$ ]] || return 1
  printf '%s\n' "$pid"
}

find_service_process() {
  local service="$1"
  local pid
  while IFS= read -r pid; do
    [[ -n "$pid" && "$pid" =~ ^[0-9]+$ ]] || continue
    pid_matches_service "$pid" "$service" && { printf '%s\n' "$pid"; return 0; }
  done < <(ps -eo pid= 2>/dev/null || true)
  return 1
}

write_service_metadata() {
  local service="$1"
  local module="$2"
  local pid="$3"
  local metadata_file tmp
  metadata_file="$(service_metadata_file "$service")"
  tmp="${metadata_file}.tmp"
  {
    printf 'service=%q\n' "$service"
    printf 'module=%q\n' "$module"
    printf 'pid=%q\n' "$pid"
    printf 'repositoryRoot=%q\n' "$REPO_ROOT"
    printf 'startedAt=%q\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
    printf 'expectedCommandMarker=%q\n' "$(service_expected_marker "$service")"
  } > "$tmp"
  mv -- "$tmp" "$metadata_file"
}

remove_service_runtime_files() {
  local service="$1"
  rm -f -- "$(service_pid_file "$service")" "$(service_started_file "$service")" "$(service_metadata_file "$service")"
}

service_runtime_state() {
  local service="$1"
  local pid_file pid discovered
  pid_file="$(service_pid_file "$service")"
  pid="$(safe_read_pid "$pid_file" || true)"
  if [[ -n "$pid" ]]; then
    if pid_matches_service "$pid" "$service"; then
      printf 'running %s\n' "$pid"
      return 0
    fi
    printf 'stale %s\n' "$pid"
    return 1
  fi
  discovered="$(find_service_process "$service" || true)"
  if [[ -n "$discovered" ]]; then
    printf 'running %s\n' "$discovered"
    return 0
  fi
  printf 'stopped \n'
  return 1
}

start_service() {
  local service="$1"
  local module="$2"
  local goal="$3"
  shift 3
  local pid_file log_file started_file
  pid_file="$(service_pid_file "$service")"
  log_file="$(service_log_file "$service")"
  started_file="$(service_started_file "$service")"

  if [[ -f "$pid_file" ]]; then
    local existing
    if existing="$(safe_read_pid "$pid_file")" && pid_matches_service "$existing" "$service"; then
      die "$(service_label "$service") is already running with PID ${existing}"
    fi
    warn "Removing stale PID file for $(service_label "$service"): $pid_file"
    remove_service_runtime_files "$service"
  fi

  log "Starting $(service_label "$service"); log: $log_file"
  local pid
  (
    cd -- "$REPO_ROOT"
    export LOG_DIR="$DEMO_LOG_DIR"
    nohup ./mvnw -pl "$module" "$goal" "$@" > "$log_file" 2>&1 &
    printf '%s\n' "$!" > "$pid_file"
  )
  pid="$(safe_read_pid "$pid_file")"
  write_service_metadata "$service" "$module" "$pid"
  printf '%s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" > "$started_file"
}

stop_service() {
  local service="$1"
  local timeout="${2:-15}"
  local module pid_file pid
  module="$(service_module "$service")"
  pid_file="$(service_pid_file "$service")"

  if ! pid="$(safe_read_pid "$pid_file")"; then
    pid="$(find_service_process "$service" || true)"
    if [[ -z "$pid" ]]; then
      remove_service_runtime_files "$service"
      log "$(service_label "$service") is not running"
      return 0
    fi
  fi

  if ! pid_matches_service "$pid" "$service"; then
    local discovered
    discovered="$(find_service_process "$service" || true)"
    if [[ -n "$discovered" ]]; then
      warn "Recorded PID ${pid} is stale for $(service_label "$service"); using owned service PID ${discovered}"
      pid="$discovered"
    elif ! is_pid_alive "$pid"; then
      warn "Removing stale PID file for $(service_label "$service"): $pid_file"
      remove_service_runtime_files "$service"
      return 0
    else
      warn "Refusing to signal PID ${pid}; it does not look like module ${module}"
      return 1
    fi
  fi

  log "Stopping $(service_label "$service") PID ${pid}"
  kill -TERM "$pid" >/dev/null 2>&1 || true
  local waited=0
  while is_pid_alive "$pid" && [[ "$waited" -lt "$timeout" ]]; do
    sleep 1
    waited=$((waited + 1))
  done
  if is_pid_alive "$pid"; then
    warn "$(service_label "$service") did not stop after ${timeout}s; sending SIGKILL"
    kill -KILL "$pid" >/dev/null 2>&1 || true
  fi
  remove_service_runtime_files "$service"
}

service_alive() {
  local service="$1"
  local state
  state="$(service_runtime_state "$service" || true)"
  [[ "$state" == running* ]]
}

service_recorded_alive() {
  local service="$1"
  local pid
  pid="$(safe_read_pid "$(service_pid_file "$service")" || true)"
  [[ -n "$pid" ]] && pid_matches_service "$pid" "$service"
}

tail_log() {
  local service="$1"
  local lines="${2:-40}"
  local log_file
  log_file="$(service_log_file "$service")"
  if [[ -f "$log_file" ]]; then
    tail -n "$lines" "$log_file" >&2 || true
  else
    warn "No log file yet for $(service_label "$service"): $log_file"
  fi
}

wait_for_log() {
  local service="$1"
  local pattern="$2"
  local timeout="${3:-45}"
  local elapsed=0
  local log_file
  log_file="$(service_log_file "$service")"
  while [[ "$elapsed" -lt "$timeout" ]]; do
    service_alive "$service" || { tail_log "$service"; return 1; }
    if [[ -f "$log_file" ]] && grep -E "$pattern" "$log_file" >/dev/null 2>&1; then
      return 0
    fi
    sleep 1
    elapsed=$((elapsed + 1))
  done
  warn "Timed out waiting for $(service_label "$service") log pattern: $pattern"
  tail_log "$service"
  return 1
}

service_log_contains() {
  local service="$1"
  local text="$2"
  local log_file
  log_file="$(service_log_file "$service")"
  [[ -f "$log_file" ]] && grep -F -- "$text" "$log_file" >/dev/null 2>&1
}

approval_client_startup_evidence_present() {
  service_log_contains approval-client "RabbitMQ approval-client topology declared" &&
    service_log_contains approval-client "q.approval-client.pending" &&
    service_log_contains approval-client "Approval client backend startup completed"
}

monitor_startup_evidence_present() {
  service_log_contains monitor "Monitor multicast receiver thread started"
}

wait_for_port() {
  local host="$1"
  local port="$2"
  local timeout="${3:-45}"
  python3 - "$host" "$port" "$timeout" <<'PY'
import socket
import sys
import time
host, port, timeout = sys.argv[1], int(sys.argv[2]), float(sys.argv[3])
deadline = time.time() + timeout
while time.time() < deadline:
    try:
        with socket.create_connection((host, port), timeout=1):
            sys.exit(0)
    except OSError:
        time.sleep(0.5)
sys.exit(1)
PY
}

wait_for_rest() {
  local timeout="${1:-60}"
  python3 - "$REST_BASE_URL" "$timeout" <<'PY'
import json
import sys
import time
import urllib.error
import urllib.request
url = sys.argv[1].rstrip("/") + "/stats"
deadline = time.time() + float(sys.argv[2])
while time.time() < deadline:
    try:
        with urllib.request.urlopen(url, timeout=2) as response:
            body = response.read().decode("utf-8")
            json.loads(body)
            if response.status == 200:
                sys.exit(0)
    except (OSError, urllib.error.URLError, json.JSONDecodeError):
        pass
    time.sleep(1)
sys.exit(1)
PY
}

rabbitmqctl_available() {
  command -v rabbitmqctl >/dev/null 2>&1
}

RABBITMQCTL_LAST_STDOUT=""
RABBITMQCTL_LAST_STDERR=""
RABBITMQCTL_LAST_STATUS=0
RABBITMQCTL_LAST_CLASSIFICATION=""

rabbitmqctl_sanitized_stderr() {
  local message="$RABBITMQCTL_LAST_STDERR"
  if [[ -n "${RABBITMQ_PASSWORD:-}" ]]; then
    message="${message//"$RABBITMQ_PASSWORD"/[redacted]}"
  fi
  printf '%s\n' "$message" \
    | sed -E \
        -e 's/(erlang[ -]?cookie)[^[:space:]]*/\1 [redacted]/Ig' \
        -e 's/([A-Z_]*COOKIE=)[^[:space:]]+/\1[redacted]/g' \
        -e 's/(--erlang-cookie[= ]+)[^[:space:]]+/\1[redacted]/Ig'
}

rabbitmqctl_capture() {
  local stderr_file
  local had_errexit=false
  local status
  stderr_file="$(mktemp "${TMPDIR:-/tmp}/rabbitmqctl.stderr.XXXXXX")"

  case "$-" in
    *e*) had_errexit=true; set +e ;;
  esac

  RABBITMQCTL_LAST_STDOUT="$(rabbitmqctl "$@" 2>"$stderr_file")"
  status=$?
  RABBITMQCTL_LAST_STDERR="$(<"$stderr_file")"
  RABBITMQCTL_LAST_STATUS="$status"
  if [[ "$status" -eq 0 ]]; then
    RABBITMQCTL_LAST_CLASSIFICATION=""
  fi
  rm -f -- "$stderr_file"

  if [[ "$had_errexit" == true ]]; then
    set -e
  fi
  return "$status"
}

rabbitmqctl_classify_failure() {
  local command_name="$1"
  local output="${RABBITMQCTL_LAST_STDOUT}"$'\n'"${RABBITMQCTL_LAST_STDERR}"
  local normalized="${output,,}"

  if [[ "$command_name" == "authenticate_user" && "$normalized" == *"failed to authenticate user"* ]]; then
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ credentials rejected"
  elif [[ "$normalized" == *"cookie"* || "$normalized" == *"permission denied"* || "$normalized" == *"operation not permitted"* || "$normalized" == *"eacces"* ]]; then
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ CLI not usable by current OS user"
  elif [[ "$normalized" == *"unable to connect"* || "$normalized" == *"nodedown"* || "$normalized" == *"could not contact"* || "$normalized" == *"epmd"* || "$normalized" == *"timed out"* || "$normalized" == *"target node"* ]]; then
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ node unavailable to CLI"
  else
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ CLI execution error"
  fi
}

rabbitmqctl_verify_usable() {
  if ! rabbitmqctl_available; then
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ CLI unavailable"
    return 2
  fi
  if rabbitmqctl_capture -q status; then
    RABBITMQCTL_LAST_CLASSIFICATION=""
    return 0
  fi
  rabbitmqctl_classify_failure "status"
  return 1
}

rabbitmq_broker_is_local() {
  local host="${1,,}"
  case "$host" in
    127.*|localhost|::1|0:0:0:0:0:0:0:1)
      return 0
      ;;
  esac

  local short_name fqdn
  short_name="$(hostname -s 2>/dev/null || true)"
  fqdn="$(hostname -f 2>/dev/null || true)"
  [[ -n "$short_name" && "$host" == "${short_name,,}" ]] && return 0
  [[ -n "$fqdn" && "$host" == "${fqdn,,}" ]] && return 0
  return 1
}

rabbitmqctl_authenticate_user() {
  local user="$1"
  local had_xtrace=false
  local status

  case "$-" in
    *x*) had_xtrace=true; set +x ;;
  esac

  rabbitmqctl_capture -q authenticate_user "$user" "$RABBITMQ_PASSWORD" >/dev/null
  status=$?
  [[ "$status" -eq 0 ]] || rabbitmqctl_classify_failure "authenticate_user"

  if [[ "$had_xtrace" == true ]]; then
    set -x
  fi
  return "$status"
}

rabbitmq_vhost_exists() {
  local vhost="$1"
  if ! rabbitmqctl_capture -q list_vhosts name; then
    rabbitmqctl_classify_failure "list_vhosts"
    return 2
  fi
  printf '%s\n' "$RABBITMQCTL_LAST_STDOUT" | awk 'NF {print $1}' | grep -Fx -- "$vhost" >/dev/null 2>&1
}

rabbitmq_user_has_vhost_permissions() {
  local user="$1"
  local vhost="$2"
  if ! rabbitmqctl_capture -q list_user_permissions "$user"; then
    rabbitmqctl_classify_failure "list_user_permissions"
    return 2
  fi
  printf '%s\n' "$RABBITMQCTL_LAST_STDOUT" | awk 'NF {print $1}' | grep -Fx -- "$vhost" >/dev/null 2>&1
}

rabbitmq_queue_exists() {
  local queue="$1"
  local state
  state="$(rabbitmq_queue_state "$queue")"
  case "$state" in
    PRESENT) return 0 ;;
    ABSENT) return 1 ;;
    *) return 2 ;;
  esac
}

rabbitmq_queue_state() {
  local queue="$1"
  if ! rabbitmqctl_available; then
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ CLI unavailable"
    printf '%s\n' "UNKNOWN"
    return 0
  fi
  if ! rabbitmqctl_capture -q -p "$DEMO_RABBITMQ_VHOST" list_queues name; then
    rabbitmqctl_classify_failure "list_queues"
    printf '%s\n' "UNKNOWN"
    return 0
  fi
  if printf '%s\n' "$RABBITMQCTL_LAST_STDOUT" | awk 'NF {print $1}' | grep -Fx -- "$queue" >/dev/null 2>&1; then
    printf '%s\n' "PRESENT"
  else
    printf '%s\n' "ABSENT"
  fi
}

rabbitmq_warn_queue_unknown_once() {
  local detail="$1"
  if [[ "${RABBITMQ_QUEUE_UNKNOWN_WARNED:-false}" == true ]]; then
    return 0
  fi
  warn "${RABBITMQCTL_LAST_CLASSIFICATION:-RabbitMQ CLI unavailable}; ${detail}"
  RABBITMQ_QUEUE_UNKNOWN_WARNED=true
}

rabbitmq_queue_metrics() {
  if ! rabbitmqctl_available; then
    RABBITMQCTL_LAST_CLASSIFICATION="RabbitMQ CLI unavailable"
    warn "${RABBITMQCTL_LAST_CLASSIFICATION}; queue metrics unavailable"
    return 2
  fi
  if ! rabbitmqctl_capture -q -p "$DEMO_RABBITMQ_VHOST" list_queues name messages_ready messages_unacknowledged consumers; then
    rabbitmqctl_classify_failure "list_queues"
    warn "${RABBITMQCTL_LAST_CLASSIFICATION}; queue metrics unavailable"
    return 2
  fi
  printf '%s\n' "$RABBITMQCTL_LAST_STDOUT"
}

count_xml_files() {
  local dir="$1"
  if [[ ! -d "$dir" ]]; then
    printf '0\n'
    return 0
  fi
  find "$dir" -maxdepth 1 -type f -name '*.xml' -print | wc -l | tr -d ' '
}

require_rabbitmq_password() {
  [[ -n "${RABBITMQ_PASSWORD:-}" ]] || die "RABBITMQ_PASSWORD must be set in the environment"
}
