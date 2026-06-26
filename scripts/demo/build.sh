#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

main() {
  local skip_tests=false
  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --skip-tests) skip_tests=true ;;
      -h|--help)
        printf 'Usage: %s [--skip-tests]\n' "$0"
        return 0
        ;;
      *) die "Unknown argument: $1" ;;
    esac
    shift
  done

  cd -- "$REPO_ROOT"
  if [[ "$skip_tests" == false ]]; then
    log "Running full Maven verification"
    ./mvnw clean verify
    log "Installing reactor artifacts without rerunning tests"
    ./mvnw install -DskipTests
  else
    warn "Skipping tests because --skip-tests was supplied"
    ./mvnw install -DskipTests
  fi
  log "Checking whitespace with git diff --check"
  git diff --check
}

main "$@"
