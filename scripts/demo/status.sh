#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

JSON=false

main() {
  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --json) JSON=true ;;
      -h|--help) printf 'Usage: %s [--json]\n' "$0"; exit 0 ;;
      *) die "Unknown argument: $1" ;;
    esac
    shift
  done

  init_run existing
  local failed=0
  if [[ "$JSON" == true ]]; then
    python3 "${SCRIPT_DIR}/verify_demo.py" --run-env "$RUN_ENV" --phase status-json
    exit $?
  fi

  printf 'Run ID: %s\n' "$DEMO_RUN_ID"
  printf 'Redis DB: %s\n' "$DEMO_REDIS_DATABASE"
  printf 'REST URL: %s\n' "$REST_BASE_URL"
  printf 'Manifest: %s\n' "$MANIFEST_PATH"
  printf 'Inbox XML: %s\n' "$(count_xml_files "$INBOX_DIR")"
  printf 'Processed XML: %s\n' "$(count_xml_files "$PROCESSED_DIR")"
  printf '\nServices:\n'
  local service state_line state pid
  for service in "${SERVICE_NAMES[@]}"; do
    state_line="$(service_runtime_state "$service" || true)"
    state="${state_line%% *}"
    pid="${state_line#* }"
    [[ "$pid" == "$state" ]] && pid=""
    if [[ "$state" == "stale" ]]; then
      failed=1
    fi
    printf '  %-18s %-8s pid=%s log=%s\n' "$(service_label "$service")" "$state" "${pid:-}" "$(service_log_file "$service")"
  done

  if [[ -f "$MANIFEST_PATH" ]]; then
    python3 "${SCRIPT_DIR}/verify_demo.py" --run-env "$RUN_ENV" --phase manifest-only || true
    if service_alive rest-api; then
      python3 "${SCRIPT_DIR}/verify_demo.py" --run-env "$RUN_ENV" --phase rest-counts || true
    fi
  fi
  printf '\nRabbitMQ queues:\n'
  rabbitmq_queue_metrics || true
  return "$failed"
}

main "$@"
