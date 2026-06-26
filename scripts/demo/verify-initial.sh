#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

main() {
  if "${SCRIPT_DIR}/verify.sh" --phase initial; then
    log "Initial verification passed"
  else
    local status=$?
    warn "Initial verification failed"
    return "$status"
  fi
}

main "$@"
