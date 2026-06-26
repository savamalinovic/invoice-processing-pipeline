#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

STARTED_SERVICES=()

cleanup_started() {
  local status=$?
  if [[ "$status" -ne 0 && "${#STARTED_SERVICES[@]}" -gt 0 ]]; then
    warn "GUI startup failed; stopping GUI processes started by this invocation"
    local service
    for (( idx=${#STARTED_SERVICES[@]}-1; idx>=0; idx-- )); do
      service="${STARTED_SERVICES[$idx]}"
      stop_service "$service" 10 || true
    done
  fi
  exit "$status"
}

trap cleanup_started EXIT

require_display() {
  [[ -n "${DISPLAY:-}" || -n "${WAYLAND_DISPLAY:-}" ]] || die "No JavaFX display found. Use WSLg/X11/Wayland and set DISPLAY or WAYLAND_DISPLAY."
}

main() {
  init_run existing
  require_display
  require_rabbitmq_password

  start_service approval-client "approval-client" "javafx:run" \
    -Drabbitmq.virtual.host="$DEMO_RABBITMQ_VHOST"
  STARTED_SERVICES+=("approval-client")
  wait_for_log approval-client 'RabbitMQ approval-client topology declared.*q\.approval-client\.pending' 60
  wait_for_log approval-client 'Approval client backend startup completed' 30

  start_service monitor "monitor-client" "javafx:run" \
    -Dmulticast.group="$MULTICAST_GROUP" \
    -Dmulticast.port="$MULTICAST_PORT" \
    -Dmulticast.network.interface="$MULTICAST_NETWORK_INTERFACE"
  STARTED_SERVICES+=("monitor")
  wait_for_log monitor 'Monitor multicast receiver thread started' 60

  local queue_state
  queue_state="$(rabbitmq_queue_state "q.approval-client.pending")"
  case "$queue_state" in
    PRESENT) ;;
    ABSENT) warn "q.approval-client.pending not visible through rabbitmqctl" ;;
    UNKNOWN) rabbitmq_warn_queue_unknown_once "GUI readiness uses process/log checks for q.approval-client.pending" ;;
  esac

  trap - EXIT
  log "GUI applications started for run ${DEMO_RUN_ID}"
}

main "$@"
