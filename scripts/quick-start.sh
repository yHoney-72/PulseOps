#!/bin/sh
set -eu

# PulseOps 1-Command Control Plane Quick Setup
# Creates .env with generated secrets (0600) if missing, starts Docker Compose,
# waits for Brain Service health, and prints consumer connection instructions.
# Pass --demo to also start live demo microservices + Portfolio Demo login mode.

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
ROOT_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
ENV_FILE="$ROOT_DIR/.env"
EXAMPLE_FILE="$ROOT_DIR/.env.example"

BUILD_FLAG="--build"
DEMO_MODE="false"
for arg in "$@"; do
    case "$arg" in
        --no-build)
            BUILD_FLAG=""
            ;;
        --demo)
            DEMO_MODE="true"
            ;;
        -h|--help)
            cat <<'EOF'
Usage: ./scripts/quick-start.sh [--demo] [--no-build]

Options:
  --demo       Start control plane + live demo services (demo-orders-service,
               demo-payments-service) with opt-in Portfolio Demo UI login
  --no-build   Start services without rebuilding Docker images
  -h, --help   Show this help text
EOF
            exit 0
            ;;
        *)
            printf 'Unknown option: %s\n' "$arg" >&2
            exit 2
            ;;
    esac
done

require_cmd() {
    if ! command -v "$1" >/dev/null 2>&1; then
        printf 'Missing required command: %s\n' "$1" >&2
        exit 1
    fi
}

require_cmd docker
require_cmd curl

if ! docker compose version >/dev/null 2>&1; then
    printf '%s\n' 'Docker Compose v2 (`docker compose`) is required.' >&2
    exit 1
fi

generate_secret() {
    if command -v openssl >/dev/null 2>&1; then
        openssl rand -hex 24
    else
        od -An -tx1 -N24 /dev/urandom | tr -d ' \n'
    fi
}

set_env_var_if_empty() {
    key="$1"
    val="$2"
    tmp_file="${ENV_FILE}.tmp"
    umask 077
    awk -v k="$key" -v v="$val" '
        BEGIN { updated = 0 }
        $0 ~ ("^" k "=$") { print k "=" v; updated = 1; next }
        { print }
        END { if (!updated) print k "=" v }
    ' "$ENV_FILE" > "$tmp_file"
    mv "$tmp_file" "$ENV_FILE"
    chmod 600 "$ENV_FILE"
}

if [ ! -f "$ENV_FILE" ]; then
    if [ ! -f "$EXAMPLE_FILE" ]; then
        printf 'Missing %s; cannot initialize .env.\n' "$EXAMPLE_FILE" >&2
        exit 1
    fi
    umask 077
    cp "$EXAMPLE_FILE" "$ENV_FILE"
    chmod 600 "$ENV_FILE"

    set_env_var_if_empty "PULSEOPS_DB_PASSWORD" "$(generate_secret)"
    set_env_var_if_empty "KEYCLOAK_ADMIN_PASSWORD" "$(generate_secret)"
    set_env_var_if_empty "PULSEOPS_API_KEY" "$(generate_secret)"
    set_env_var_if_empty "PULSEOPS_OPERATOR_API_KEY" "$(generate_secret)"
    set_env_var_if_empty "PULSEOPS_METRICS_TOKEN" "$(generate_secret)"

    printf 'Created %s (mode 0600) with generated secrets.\n' "$ENV_FILE"
else
    chmod 600 "$ENV_FILE" 2>/dev/null || true
    printf 'Using existing %s.\n' "$ENV_FILE"
fi

# Read bind host safely without printing secrets
bind_host="$(awk -F= '/^PULSEOPS_BIND_HOST=/{print $2; exit}' "$ENV_FILE" || true)"
bind_host="${bind_host:-127.0.0.1}"

wait_for_health() {
    name="$1"
    url="$2"
    max_attempts="${3:-45}"
    attempts=0
    printf 'Waiting for %s health at %s...\n' "$name" "$url"
    until curl --silent --fail --max-time 3 "$url" >/dev/null 2>&1; do
        attempts=$((attempts + 1))
        if [ "$attempts" -ge "$max_attempts" ]; then
            printf '%s did not become healthy within %s seconds.\n' "$name" "$((max_attempts * 2))" >&2
            printf 'Check logs with: docker compose -f "%s/docker-compose.yml" logs\n' "$ROOT_DIR" >&2
            exit 1
        fi
        sleep 2
    done
}

if [ "$DEMO_MODE" = "true" ]; then
    printf 'Starting PulseOps Portfolio Demo (Control Plane + 2 Live Microservices)...\n'
    PULSEOPS_DEMO_MODE="true" \
    PULSEOPS_CASCADE_DEPENDENCIES="demo-orders-service->demo-payments-service" \
    docker compose -f "$ROOT_DIR/docker-compose.yml" --env-file "$ENV_FILE" \
        --profile demo up -d ${BUILD_FLAG:+$BUILD_FLAG} \
        postgres mcp-server brain-service demo-orders-service demo-payments-service

    wait_for_health "Brain Service" "http://${bind_host}:8084/actuator/health" 60
    wait_for_health "demo-orders-service" "http://${bind_host}:8089/actuator/health" 45
    wait_for_health "demo-payments-service" "http://${bind_host}:8090/actuator/health" 45

    # Seed initial HTTP traffic so latency & snapshot evidence appear immediately
    curl --silent --max-time 3 "http://${bind_host}:8089/api/orders/demo-101" >/dev/null 2>&1 || true
    curl --silent --max-time 3 "http://${bind_host}:8090/api/orders/demo-202" >/dev/null 2>&1 || true
    sleep 2

    cat <<EOF

PulseOps Portfolio Demo is UP!
  Dashboard & Brain API : http://${bind_host}:8084/
  MCP Server            : http://${bind_host}:8085/
  demo-orders-service   : http://${bind_host}:8089/api/orders/demo-101
  demo-payments-service : http://${bind_host}:8090/api/orders/demo-202
  Env file              : ${ENV_FILE} (secrets kept inside .env, not printed)

On InstaBox (or remote demo):
  1. Open the "Ports" tab in InstaBox and expose port 8084 (HTTP).
  2. Open the generated https://... URL (or http://localhost:8084 inside InstaBox browser).
  3. Click "Launch Portfolio Demo" to explore live services, Chaos injection,
     Live Healing, Cascading dependency graph, and Incident workflows.
  4. Click "Save snapshot" in InstaBox once running so future demos resume in seconds.
EOF
    exit 0
fi

printf 'Starting PulseOps control plane via Docker Compose...\n'
if [ -n "$BUILD_FLAG" ]; then
    docker compose -f "$ROOT_DIR/docker-compose.yml" --env-file "$ENV_FILE" up -d --build
else
    docker compose -f "$ROOT_DIR/docker-compose.yml" --env-file "$ENV_FILE" up -d
fi

wait_for_health "Brain Service" "http://${bind_host}:8084/actuator/health" 45

cat <<EOF

PulseOps Control Plane is UP!
  Dashboard & Brain API : http://${bind_host}:8084/
  MCP Server            : http://${bind_host}:8085/
  Keycloak (optional)   : http://${bind_host}:8086/
  Env file              : ${ENV_FILE} (secrets kept inside .env, not printed)

Next — connect any Spring Boot 3.x (Java 17+) Servlet app in ~2 minutes:

  1. Add Starter to your app's pom.xml:
       <dependency>
           <groupId>io.github.yhoney-72</groupId>
           <artifactId>pulseops-spring-boot-starter</artifactId>
           <version>1.0.0</version>
       </dependency>

  2. Annotate your @SpringBootApplication class with @EnablePulseOps

  3. Add to your app's application.yaml (chaos filter stays OFF by default):
       pulseops:
         enabled: true
         server-url: \${PULSEOPS_SERVER_URL:http://${bind_host}:8084}
         chaos:
           enabled: false
         security:
           api-key: \${PULSEOPS_API_KEY:}
           actuator-token: \${PULSEOPS_METRICS_TOKEN:}

  4. Load the generated keys from .env before starting your Spring Boot app:
       set -a && . "${ENV_FILE}" && set +a
       # (If Brain Service is in Docker and your app runs on the host Linux/macOS, also set:)
       export PULSEOPS_HOST_IP=host.docker.internal
EOF
