#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

main() {
  init_run existing
  local status=0
  local service
  for service in watcher parser validator enrichment approval-service rest-api aggregator approval-client monitor; do
    stop_service "$service" 20 || status=1
  done
  log "Stop completed for run ${DEMO_RUN_ID}; logs and manifest retained under ${RUNTIME_ROOT}"
  return "$status"
}

main "$@"
