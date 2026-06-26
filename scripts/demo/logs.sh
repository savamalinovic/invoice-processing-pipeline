#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

main() {
  init_run existing
  local files=()
  local service file
  for service in "${SERVICE_NAMES[@]}"; do
    file="$(service_log_file "$service")"
    [[ -f "$file" ]] && files+=("$file")
  done
  [[ "${#files[@]}" -gt 0 ]] || die "No service logs exist yet for run ${DEMO_RUN_ID}"
  log "Following logs for run ${DEMO_RUN_ID}; Ctrl+C stops only the log follower"
  tail -F "${files[@]}"
}

main "$@"
