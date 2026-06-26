#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

ALLOW_PENDING=false

usage() {
  printf 'Usage: %s [--allow-pending]\n' "$0"
}

parse_args() {
  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --allow-pending) ALLOW_PENDING=true ;;
      -h|--help) usage; exit 0 ;;
      *) die "Unknown argument: $1" ;;
    esac
    shift
  done
}

main() {
  parse_args "$@"
  if [[ "$ALLOW_PENDING" == true ]]; then
    "${SCRIPT_DIR}/verify.sh" --phase final --allow-pending
  else
    "${SCRIPT_DIR}/verify.sh" --phase final
  fi
}

main "$@"
