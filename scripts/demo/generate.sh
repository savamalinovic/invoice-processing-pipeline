#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

WITHOUT_GUIS=false
OVERWRITE=false
PACED_MS=""

usage() {
  printf 'Usage: %s [--without-guis] [--overwrite] [--paced milliseconds]\n' "$0"
}

parse_args() {
  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --without-guis) WITHOUT_GUIS=true ;;
      --overwrite) OVERWRITE=true ;;
      --paced)
        shift
        [[ "$#" -gt 0 ]] || die "--paced requires milliseconds"
        PACED_MS="$1"
        [[ "$PACED_MS" =~ ^[0-9]+$ ]] || die "--paced milliseconds must be numeric"
        ;;
      -h|--help) usage; exit 0 ;;
      *) die "Unknown argument: $1" ;;
    esac
    shift
  done
}

require_backend_ready() {
  local service
  for service in aggregator rest-api approval-service enrichment validator parser watcher; do
    service_alive "$service" || die "$(service_label "$service") is not running"
  done
  wait_for_rest 10 || die "REST API is not ready"
}

require_guis_ready() {
  if [[ "$WITHOUT_GUIS" == true ]]; then
    warn "--without-guis selected: pending approvals will not be manually actionable and multicast approvals may be missed"
    return 0
  fi
  service_recorded_alive approval-client || die "Approval Client is not running from the current demo run"
  approval_client_startup_evidence_present || die "Approval Client startup evidence is incomplete in $(service_log_file approval-client)"
  service_recorded_alive monitor || die "Monitor Client is not running from the current demo run"
  monitor_startup_evidence_present || die "Monitor Client receiver startup evidence is incomplete in $(service_log_file monitor)"

  local queue_state
  queue_state="$(rabbitmq_queue_state "q.approval-client.pending")"
  case "$queue_state" in
    PRESENT)
      ;;
    ABSENT)
      die "q.approval-client.pending does not exist"
      ;;
    UNKNOWN)
      rabbitmq_warn_queue_unknown_once "using Approval Client process/log evidence for q.approval-client.pending"
      ;;
    *)
      die "Unexpected RabbitMQ queue state for q.approval-client.pending: ${queue_state}"
      ;;
  esac
}

main() {
  parse_args "$@"
  init_run existing
  require_backend_ready
  require_guis_ready
  assert_under_demo_base "$INBOX_DIR"
  assert_under_demo_base "$STAGING_DIR"
  assert_under_demo_base "$MANIFEST_DIR"

  if [[ -e "$MANIFEST_PATH" && "$OVERWRITE" == false ]]; then
    die "Manifest already exists: ${MANIFEST_PATH}; use --overwrite for an explicit rerun"
  fi

  local release_mode="BURST"
  local release_delay="0"
  if [[ -n "$PACED_MS" ]]; then
    release_mode="PACED"
    release_delay="$PACED_MS"
  fi

  log "Generating invoices into ${INBOX_DIR}"
  (
    cd -- "$REPO_ROOT"
    export LOG_DIR="$DEMO_LOG_DIR"
    ./mvnw -pl invoice-generator exec:java \
      -Dgenerator.output.directory="$INBOX_DIR" \
      -Dgenerator.staging.directory="$STAGING_DIR" \
      -Dgenerator.manifest.path="$MANIFEST_PATH" \
      -Dgenerator.invoice.id.prefix="$GENERATOR_INVOICE_ID_PREFIX" \
      -Dgenerator.client.jib.prefix="$GENERATOR_CLIENT_JIB_PREFIX" \
      -Dgenerator.release.mode="$release_mode" \
      -Dgenerator.release.delay.ms="$release_delay" \
      -Dgenerator.overwrite="$OVERWRITE"
  )

  [[ -f "$MANIFEST_PATH" ]] || die "Generator did not produce manifest: ${MANIFEST_PATH}"
  python3 "${SCRIPT_DIR}/verify_demo.py" --run-env "$RUN_ENV" --phase manifest-only
  log "Generation completed for run ${DEMO_RUN_ID}"
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  main "$@"
fi
