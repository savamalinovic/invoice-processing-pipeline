#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

PHASE="initial"
EXTRA_ARGS=()

usage() {
  printf 'Usage: %s [--phase initial|final] [verify_demo.py options]\n' "$0"
}

main() {
  init_run existing
  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --phase)
        shift
        [[ "$#" -gt 0 ]] || die "--phase requires initial or final"
        PHASE="$1"
        ;;
      -h|--help) usage; exit 0 ;;
      *) EXTRA_ARGS+=("$1") ;;
    esac
    shift
  done

  python3 "${SCRIPT_DIR}/verify_demo.py" --run-env "$RUN_ENV" --phase "$PHASE" "${EXTRA_ARGS[@]}"
  log "RabbitMQ queue metrics:"
  rabbitmq_queue_metrics || true
}

main "$@"
