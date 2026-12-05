#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

check_stats_http_200() {
  init_run existing
  local stats_url="${REST_BASE_URL%/}/stats"
  python3 - "$stats_url" <<'PY'
import sys
import urllib.error
import urllib.request

url = sys.argv[1]
try:
    with urllib.request.urlopen(url, timeout=5) as response:
        if response.status != 200:
            raise SystemExit(f"expected HTTP 200 from {url}; got {response.status}")
except urllib.error.HTTPError as exc:
    raise SystemExit(f"expected HTTP 200 from {url}; got {exc.code}")
except (OSError, urllib.error.URLError) as exc:
    raise SystemExit(f"failed to reach {url}: {exc}")
PY
  log "Verified ${stats_url} returned HTTP 200"
}

main() {
  [[ "$(pwd -P)" == "$REPO_ROOT" ]] || die "Run from repository root: ${REPO_ROOT}"
  [[ -n "${DEMO_RUN_ID:-}" ]] || export DEMO_RUN_ID="demo-01"
  require_rabbitmq_password

  "${SCRIPT_DIR}/preflight.sh" --with-guis
  "${SCRIPT_DIR}/start-backend.sh"
  "${SCRIPT_DIR}/status.sh"
  check_stats_http_200
  "${SCRIPT_DIR}/start-guis.sh"
  "${SCRIPT_DIR}/status.sh"
  "${SCRIPT_DIR}/generate.sh"

  log "Next command: scripts/demo/verify-initial.sh"
}

main "$@"
