#!/bin/sh
set -eu

base_url="${PULSEOPS_BASE_URL:-http://127.0.0.1:8084}"
base_url="${base_url%/}"

if [ -z "${PULSEOPS_OPERATOR_API_KEY:-}" ]; then
    printf '%s\n' "Set PULSEOPS_OPERATOR_API_KEY to the Brain Service service-account key." >&2
    exit 2
fi

umask 077
header_file="$(mktemp)"
cleanup() {
    rm -f "$header_file"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
printf 'X-PulseOps-Operator-Key: %s\n' "$PULSEOPS_OPERATOR_API_KEY" > "$header_file"

request_status() {
    curl --silent --show-error --output /dev/null --write-out '%{http_code}' \
        --connect-timeout 5 --max-time 15 "$@"
}

health_status="$(request_status "$base_url/actuator/health")"
if [ "$health_status" != "200" ]; then
    printf 'Brain Service health check returned HTTP %s (expected 200).\n' "$health_status" >&2
    exit 1
fi

unauthenticated_status="$(request_status "$base_url/api/v1/control-plane/services")"
if [ "$unauthenticated_status" != "401" ]; then
    printf 'Unauthenticated control-plane request returned HTTP %s (expected 401).\n' \
        "$unauthenticated_status" >&2
    exit 1
fi

services_status="$(request_status \
    --header "@$header_file" \
    "$base_url/api/v1/control-plane/services")"
if [ "$services_status" != "200" ]; then
    printf 'Authenticated control-plane request returned HTTP %s (expected 200).\n' \
        "$services_status" >&2
    exit 1
fi

history_status="$(request_status \
    --header "@$header_file" \
    "$base_url/api/v1/action-history?page=0&limit=1")"
if [ "$history_status" != "200" ]; then
    printf 'Authenticated action-history request returned HTTP %s (expected 200).\n' \
        "$history_status" >&2
    exit 1
fi

printf 'Brain Service live checks passed at %s (health, auth boundary, service inventory, action history).\n' \
    "$base_url"
