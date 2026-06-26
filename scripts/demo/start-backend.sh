#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

STARTED_SERVICES=()

cleanup_started() {
  local status=$?
  if [[ "$status" -ne 0 && "${#STARTED_SERVICES[@]}" -gt 0 ]]; then
    warn "Backend startup failed; stopping services started by this invocation"
    local service
    for (( idx=${#STARTED_SERVICES[@]}-1; idx>=0; idx-- )); do
      service="${STARTED_SERVICES[$idx]}"
      stop_service "$service" 10 || true
    done
  fi
  exit "$status"
}

trap cleanup_started EXIT

start_and_wait() {
  local service="$1"
  shift
  start_service "$service" "$(service_module "$service")" "exec:java" "$@"
  STARTED_SERVICES+=("$service")
}

check_backend_queue_visibility() {
  local queue="$1"
  local state
  state="$(rabbitmq_queue_state "$queue")"
  case "$state" in
    PRESENT) ;;
    ABSENT) warn "${queue} not visible through rabbitmqctl" ;;
    UNKNOWN) rabbitmq_warn_queue_unknown_once "backend queue visibility uses service process/log checks" ;;
  esac
}

main() {
  init_run create
  require_rabbitmq_password
  log "Using run ${DEMO_RUN_ID}; Redis DB ${DEMO_REDIS_DATABASE}; RabbitMQ vhost ${DEMO_RABBITMQ_VHOST}"

  start_and_wait aggregator \
    -Dredis.database="$DEMO_REDIS_DATABASE" \
    -Drabbitmq.virtual.host="$DEMO_RABBITMQ_VHOST" \
    -Dmulticast.group="$MULTICAST_GROUP" \
    -Dmulticast.port="$MULTICAST_PORT" \
    -Dmulticast.network.interface="$MULTICAST_NETWORK_INTERFACE"
  wait_for_log aggregator 'Aggregator service startup completed' 60

  start_and_wait rest-api \
    -Dredis.database="$DEMO_REDIS_DATABASE" \
    -Dhttp.host="$REST_HOST" \
    -Dhttp.port="$REST_PORT" \
    -Dhttp.base.path="$REST_BASE_PATH"
  wait_for_rest 60 || die "REST API did not become ready at ${REST_BASE_URL}"

  start_and_wait approval-service \
    -Drabbitmq.virtual.host="$DEMO_RABBITMQ_VHOST"
  wait_for_log approval-service 'Approval service startup completed|consumer registered' 60

  start_and_wait enrichment \
    -Dredis.database="$DEMO_REDIS_DATABASE" \
    -Drabbitmq.virtual.host="$DEMO_RABBITMQ_VHOST"
  wait_for_log enrichment 'Enrichment service startup completed|retry-ready invoice consumer registered' 60

  start_and_wait validator \
    -Drmi.registry.port="$RMI_PORT" \
    -Drmi.service.name="$RMI_SERVICE_NAME" \
    -Drmi.server.hostname="$RMI_HOST"
  wait_for_port "$RMI_HOST" "$RMI_PORT" 45 || die "Validator RMI port did not open"
  wait_for_log validator 'Validator RMI service bound' 45

  start_and_wait parser \
    -Dredis.database="$DEMO_REDIS_DATABASE" \
    -Drabbitmq.virtual.host="$DEMO_RABBITMQ_VHOST" \
    -Dvalidator.rmi.host="$RMI_HOST" \
    -Dvalidator.rmi.port="$RMI_PORT" \
    -Dvalidator.rmi.service.name="$RMI_SERVICE_NAME" \
    -Dparser.tcp.bind.host="$PARSER_HOST" \
    -Dparser.tcp.port="$PARSER_PORT"
  wait_for_port "$PARSER_HOST" "$PARSER_PORT" 45 || die "Parser TCP port did not open"
  wait_for_log parser 'Parser service startup completed' 45

  start_and_wait watcher \
    -Dwatcher.inbox.path="$INBOX_DIR" \
    -Dwatcher.processed.path="$PROCESSED_DIR" \
    -Dparser.tcp.host="$PARSER_HOST" \
    -Dparser.tcp.port="$PARSER_PORT"
  wait_for_log watcher 'Watcher started' 45

  check_backend_queue_visibility "q.aggregator.events"
  check_backend_queue_visibility "q.approval.enriched"
  check_backend_queue_visibility "q.enrichment.validated"
  check_backend_queue_visibility "q.enrichment.retry.delay"
  check_backend_queue_visibility "q.enrichment.retry.ready"

  trap - EXIT
  log "Backend services are ready for run ${DEMO_RUN_ID}"
  log "Run environment: ${RUN_ENV}"
}

main "$@"
