<p align="center">
  <img src="pulseops-dashboard/public/favicon.svg" alt="PulseOps Logo" width="110" />
</p>

# PulseOps

[![CI](https://github.com/yHoney-72/PulseOps/actions/workflows/ci.yml/badge.svg)](https://github.com/yHoney-72/PulseOps/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.yhoney-72/pulseops-spring-boot-starter)](https://central.sonatype.com/artifact/io.github.yhoney-72/pulseops-spring-boot-starter)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3%2B-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Java](https://img.shields.io/badge/Java-17%2B-orange)](https://adoptium.net/)
[![Build](https://img.shields.io/badge/Build-Maven%20%7C%20Gradle-02303A?logo=gradle&logoColor=white)](pulseops-spring-boot-starter/README.md#maven--gradle-dependency-consumption)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

PulseOps is a self-hostable control plane for connected Spring Boot services. Its
Starter registers applications, refreshes instance heartbeats, and reports bounded
runtime metrics. Brain Service polls health, records incidents and evidence, and serves
an operator dashboard. Optional diagnosis can use a provider configured by the operator.
Remediation is policy-gated and is not required for monitoring.

This is a pre-release development build, not a production-certified SRE platform.
The dashboard uses OIDC sessions with VIEWER,
OPERATOR, and ADMIN roles. Historical metrics (7 days) and operator action history (90 days)
are persisted in PostgreSQL. End-to-end verification covers Keycloak OIDC login/logout,
AI diagnosis (`hasCodeFix=true` diff preview and Co-Pilot approval in `DRY_RUN` mode),
Docker-to-Systemd failover, and graceful `SIGTERM` shutdown; see
[SECURITY.md](SECURITY.md) for security boundaries and disabled unsafe execution controls
(`DISABLED_UNSANDBOXED_EXECUTION`, `LOCAL_JVM` restart).

## Dashboard Preview

| Operations Overview & Registered Services | Incident Response & Lifecycle |
|---|---|
| ![PulseOps Operations Overview](docs/images/dashboard-overview.png) | ![PulseOps Incident Response](docs/images/incident-response.png) |

## Architecture

```mermaid
flowchart LR
    Consumer[Spring Boot consumer] -->|Starter: registration, heartbeat, snapshots| Brain[Brain Service API]
    Brain -->|health and diagnostic probes| Consumer
    Brain --> DB[(PostgreSQL)]
    UI[Dashboard served by Brain Service] -->|operator APIs| Brain
    Brain -. optional .-> MCP[Optional MCP operations server]
    Brain -. optional diagnosis .-> AI[Configured AI provider]
```

The Starter is a Maven library for Servlet/MVC applications. Brain Service owns the
registry, health polling, incidents, database, and dashboard. PostgreSQL is separate
from each monitored application's database. Eureka, API Gateway, Order Service,
Payment Service, and MCP Server are optional supporting/sample modules; Eureka is not
required for Starter registration.

## Compatibility & Supported Stack

| Component | Supported / Verified | Notes |
|---|---|---|
| **Starter & Services Language** | **Java 17+** (17 & 21 verified; 25+ bytecode compatible) | **Java 8 and 11 are not supported.** |
| **Build Tools (Consumer)** | **Maven & Gradle** (Maven 3.8+, Gradle 8.12+ verified) | Published on Maven Central (`io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0`). |
| **Spring Boot (Starter & Consumer)** | **3.3.4** (verified); **3.0.x – 3.5.x** expected | Servlet/MVC + Logback (`jakarta.*`). **Spring Boot 2.x, Spring Boot 4.0+, and reactive-only / WebFlux apps are not supported.** |
| **Dashboard (`pulseops-dashboard`)** | **Node.js 20.19+** | React + Vite frontend served by Brain Service. |

## Quick start (local development)

### Prerequisites

- Java 17 (or newer LTS such as Java 21).
- Maven installed (`3.8.7` was used for this workspace verification).
- Docker Engine and Docker Compose for the PostgreSQL container.
- A free loopback TCP port 5433 for PostgreSQL and 8084 for Brain Service.

No root Maven reactor exists. Build modules from their own directories. The Starter and
independent consumer have no Maven wrapper.

### Build and install the Starter locally (or consume from GitHub Packages)

From the workspace root:

```sh
cd pulseops-spring-boot-starter
mvn clean install
cd ../consumer-verification
mvn clean verify
```

This installs `io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0` in the local Maven
repository (`~/.m2/repository`) and verifies the independent example against it. For external
projects, the `1.0.0` coordinates are `io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0` (see
[Starter Maven consumption](pulseops-spring-boot-starter/README.md#maven-dependency-consumption)).

### Start the Control Plane (Dashboard, Brain Service, PostgreSQL, Keycloak, MCP Server)

#### Option 1: One-command Quick Setup (recommended)

From the repository root, run the quick-start script (it generates `.env` with `0600` random secrets if missing, builds and starts Docker Compose, waits for Brain Service health, and prints copy-paste consumer config):

```sh
./scripts/quick-start.sh
```

Want a ready-to-show **Portfolio Demo** (control plane + 2 live instrumented Spring Boot microservices + one-click demo login + `demo-orders-service -> demo-payments-service` cascade edge)? Run:

```sh
./scripts/quick-start.sh --demo
```

See [deploy/instabox/README.md](deploy/instabox/README.md) for hosting this portfolio demo on **InstaBox (`instabox.sh`)** with `Save snapshot` and HTTPS port forwarding.

Or initialize `.env` from [`.env.example`](.env.example) manually (`chmod 600 .env`) and run `docker compose up -d --build`.

This single command starts:
- **Brain Service + Dashboard UI**: `http://127.0.0.1:8084`
- **MCP Server**: `http://127.0.0.1:8085`
- **PostgreSQL**: `127.0.0.1:5433` (persistent volume `pulseops-postgres-data`)
- **Keycloak (OIDC)**: `http://127.0.0.1:8086` (persistent volume `keycloak-data`; skipped in `--demo`)

> **Tip for host-run Spring Boot apps:** When Brain Service runs inside Docker and your Spring Boot app runs directly on your host machine, set `PULSEOPS_HOST_IP=host.docker.internal` (or `pulseops.registration.host-ip: host.docker.internal`) in your app so containerized Brain Service can probe your app's `/actuator/health` endpoint.

#### Option 2: Run Brain Service locally with Maven

Use a private, generated local password and distinct random consumer/operator keys. Keep
these values in your shell or a secret manager; do not commit them. In terminal 1, set
the same consumer key that you will configure for the consumer:

```sh
export PULSEOPS_DB_PASSWORD='<private PostgreSQL password>'
export PULSEOPS_API_KEY='<private consumer key>'
export PULSEOPS_OPERATOR_API_KEY='<private operator key>'
cd brain-service
docker compose up -d postgres
PULSEOPS_DB_PASSWORD="$PULSEOPS_DB_PASSWORD" \
PULSEOPS_API_KEY="$PULSEOPS_API_KEY" \
PULSEOPS_OPERATOR_API_KEY="$PULSEOPS_OPERATOR_API_KEY" \
./mvnw spring-boot:run
```

`brain-service/compose.yaml` starts PostgreSQL (and optional Keycloak) only. Its named data
volume is persistent; do not remove it unless you intentionally want to delete that database.
Brain Service binds to `127.0.0.1:8084` by default, serves the dashboard and API from the
same origin, and uses the PostgreSQL password above. If a port is already in use, identify
its owner instead of stopping an unknown service.

The optional Eureka/monitoring stack is in `eureka-server/docker-compose.yml`. Start it
from `eureka-server/` after configuring its required environment and secret files with
`docker compose up -d`. It includes Eureka, Prometheus, Grafana, Zipkin, and Alertmanager;
Grafana is available at `http://127.0.0.1:3000` and is provisioned to use Prometheus.
Eureka does not need PostgreSQL. Brain Service's PostgreSQL container is the only PulseOps
database and listens on host port 5433. On Linux, make the two Prometheus credential files
group-readable (`0640`) and set `PULSEOPS_SECRETS_GID` to their group ID (default `1000`)
so Prometheus can read them without making them world-readable.

Open [http://127.0.0.1:8084](http://127.0.0.1:8084). The dashboard requires an OIDC
provider; configure
`PULSEOPS_OIDC_ENABLED`, `PULSEOPS_OIDC_ISSUER_URI`, `PULSEOPS_OIDC_CLIENT_ID`, and
`PULSEOPS_OIDC_CLIENT_SECRET` before enabling browser login. Map the provider's role
claim with `PULSEOPS_OIDC_ROLE_CLAIM` and the `PULSEOPS_OIDC_{ADMIN,OPERATOR,VIEWER}_GROUPS`
settings. Users with no recognized group receive VIEWER access. `PULSEOPS_OPERATOR_API_KEY`
is a separate service-account credential for API clients and integration checks; it is
not a browser login and receives OPERATOR privileges. Brain Service requires the
consumer key for registration and telemetry ingestion.

### Connect the independent Spring Boot consumer

`consumer-verification/` is a small standalone Spring Boot 3.3.4 / Java 17 example. In a
second terminal, set the same consumer key and a distinct metrics token:

```sh
export PULSEOPS_API_KEY='<same private consumer key as Brain Service>'
export PULSEOPS_METRICS_TOKEN='<private metrics bearer token>'
cd consumer-verification
mvn spring-boot:run
```

The example's `application.yaml` sets `pulseops.server-url` to
`http://127.0.0.1:8084`, enables the Starter, and advertises the host-run health endpoint
on port 8089. Its application class uses `@EnablePulseOps`. No registration or heartbeat
code is written in the consumer.

On startup, the Starter registers the service and instance automatically. It repeats
registration every 15 seconds by default; each successful registration refreshes the
heartbeat. It periodically posts snapshots containing bounded runtime/application
metrics. Brain Service must be able to reach the advertised `/actuator/health` URL. For a
containerized consumer, `localhost` usually is not reachable from Brain Service; configure
a reachable advertised address and network path.

Brain Service binds to `127.0.0.1:8084` by default, keeping local JVM communication
on loopback. For a Docker consumer, set `PULSEOPS_SERVER_URL` to a host-reachable
address such as `http://host.docker.internal:8084` (configure a host-gateway mapping
on Linux when needed), and set Brain Service's `PULSEOPS_SERVER_ADDRESS` to the
specific host interface reachable from that container. Avoid `0.0.0.0` unless
required; it listens on every interface and needs appropriate firewall restrictions.
Registration, heartbeat refreshes, and snapshot submission use the same non-empty
`PULSEOPS_API_KEY`. Brain Service must be able to reach the consumer's advertised
health/log URLs; set `pulseops.registration.host-ip` if automatic container address
detection is not routable.

Verify service visibility in the dashboard or with the operator key:

```sh
curl -H "X-PulseOps-Operator-Key: $PULSEOPS_OPERATOR_API_KEY" \
  http://127.0.0.1:8084/api/v1/control-plane/services
```

The latest metrics snapshot is available to an operator at
`GET /api/v1/observability/snapshots/{instanceId}`. Historical snapshots are available
from `GET /api/v1/observability/history` and are retained for seven days. Manual action
requests and backend outcomes are available from `GET /api/v1/action-history` for 90
days. These APIs require an OIDC session or the service-account operator key.

### Integration contract

Add the dependency to the consumer `pom.xml` (Maven) or `build.gradle(.kts)` (Gradle):

**Maven:**
```xml
<dependency>
    <groupId>io.github.yhoney-72</groupId>
    <artifactId>pulseops-spring-boot-starter</artifactId>
    <version>1.0.0</version>
</dependency>
```

**Gradle (Groovy / Kotlin DSL):**
```groovy
// build.gradle
implementation 'io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0'
```
```kotlin
// build.gradle.kts
implementation("io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0")
```

Annotate the application:

```java
@SpringBootApplication
@EnablePulseOps
public class OrdersApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrdersApplication.class, args);
    }
}
```

Configure the public properties:

```yaml
spring:
  application:
    name: orders-service
server:
  port: 8080
pulseops:
  enabled: true
  server-url: ${PULSEOPS_SERVER_URL:http://127.0.0.1:8084}
  chaos:
    enabled: false # Opt-in only; leave false in production so /* chaos filter is not registered
  security:
    api-key: ${PULSEOPS_API_KEY:}
    actuator-token: ${PULSEOPS_METRICS_TOKEN:}
  registration:
    host-ip: ${PULSEOPS_HOST_IP:}
    heartbeat-interval-ms: 15000
  observability:
    enabled: true
    collection-interval-ms: 15000
```

Set `spring.application.name`, a consumer key matching Brain Service's
`PULSEOPS_API_KEY`, and a metrics bearer token when non-health Actuator endpoints are
exposed. The starter also accepts `pulseops.security.api-key` directly; do not put
secrets in source control. The advertised health endpoint must be reachable by Brain
Service. `pulseops.chaos.enabled` defaults to `false` so production traffic bypasses the
`/*` chaos filter completely, while `/pulseops/*` endpoint key protection stays active.
See the [Starter reference](pulseops-spring-boot-starter/README.md) and
[independent consumer guide](consumer-verification/README.md).

Only Java 17 and Spring Boot 3.3.4 have been verified for external Starter consumption.
Other Spring Boot versions, reactive-only applications, and non-Servlet web stacks are
not claimed as compatible. The Starter's Web MVC and Actuator dependencies are
transitive.

## Dashboard, incidents, and diagnosis

The dashboard at `http://127.0.0.1:8084/` shows registered services, instance health,
heartbeat evidence, latest metrics, and incidents. Health failures are detected after
the configured consecutive-failure threshold (two by default). A successful health
probe can resolve eligible health incidents; manually resolving an incident is not proof
that a service recovered.

Brain Service manages PostgreSQL schema upgrades with Flyway (`V1__init.sql`,
`spring.jpa.hibernate.ddl-auto=validate`) and coordinates scheduled health polling and
retention jobs across multiple Brain Service replicas with PostgreSQL-backed ShedLock
locks (`shedlock` table). If upgrading an existing database created before Flyway was
enabled, set `PULSEOPS_FLYWAY_BASELINE_ON_MIGRATE=true` on the first boot only.

AI diagnosis is disabled by default. To opt in, set a supported provider, model, and
provider credential in the **Brain Service** environment and restart it. Never put AI
credentials in consumer configuration. A diagnosis is a hypothesis, not verified cause.

Monitoring and diagnosis do not by themselves execute remediation. Brain Service defaults
to dry-run with an empty allowed-service list; actual execution is subject to operator
approval and server-side policy. `LOCAL_JVM` restart is disabled. Manual chaos and
recovery operations are live actions, not simulations.

## Security

| Secret | Purpose | Header / location |
|---|---|---|
| `PULSEOPS_API_KEY` | Consumer registration, diagnostics, and snapshot ingestion | `X-PulseOps-Key`; configure the same non-empty value on Brain Service and consumer |
| OIDC issuer/client and role claim | Dashboard user identity and VIEWER/OPERATOR/ADMIN authorization | Brain Service environment; never expose the client secret to consumers |
| `PULSEOPS_OPERATOR_API_KEY` | Service-account access to operator/control-plane APIs, live checks, and service-side chaos/heal | `X-PulseOps-Operator-Key`; receives OPERATOR role and is not a dashboard login |
| `PULSEOPS_METRICS_TOKEN` | Non-health Actuator access on Starter consumers and sample services | `Authorization: Bearer`; configure on each consumer and scraper |
| Eureka username/password | Eureka registry and non-health Actuator access in the secured sample Compose stack | HTTP Basic; provide deployment secrets and password file |
| `PULSEOPS_DB_PASSWORD` | Brain Service PostgreSQL | Brain Service and PostgreSQL process/container only |
| AI provider key | Optional provider requests | Brain Service only |

The Starter consumer key has no default; missing keys are not sent and Brain Service
rejects protected operations when its key is blank. The Starter's
`pulseops.security.operator-api-key` and `pulseops.security.actuator-token` also default
to blank. Actuator health is public with details hidden; non-health Actuator routes
require the metrics token.

OIDC sessions provide named dashboard actors and role checks. Shared-key API clients use
the single `pulseops-service-account` identity and do not provide individual user
attribution. Use HTTPS/TLS and network restrictions outside loopback development.
Consumer registration is a trust
boundary: registered endpoints are probed by Brain Service, so restrict key distribution
and egress. Eureka's supplied Compose configuration publishes only on host loopback and
uses an internal monitoring network plus an Eureka-only host bridge; Eureka HTTP traffic
is not TLS-protected and that bridge provides outbound egress. See
[SECURITY.md](SECURITY.md) before deploying.

Never commit `.env` files, `secrets/`, API keys, or OIDC/database credentials to source
control. Provide credentials via environment variables, protected `.env` files (`0600`),
or a deployment secret manager, and rotate any locally used development keys before
external deployment.

## Troubleshooting

| Symptom | Check |
|---|---|
| Consumer retries registration with 401 | Consumer and Brain Service `PULSEOPS_API_KEY` values must match; inspect the `X-PulseOps-Key` setup. |
| Consumer cannot reach Brain Service | Check `PULSEOPS_SERVER_URL`, Brain Service's loopback default and configured `PULSEOPS_SERVER_ADDRESS`, host/container network path, and firewall. |
| Service registers but is `UNKNOWN` or `UNREACHABLE` | Brain Service must reach the advertised host/IP, port, and `/actuator/health`; check routing and health response. |
| Non-health Actuator returns 401 | Supply the matching `PULSEOPS_METRICS_TOKEN` as a bearer token. Health remains public. |
| Dashboard sign-in is unavailable | Enable OIDC and configure the issuer, client credentials, role claim, and callback URL in the identity provider. |
| Service-account API request returns 401 | Use the Brain Service `PULSEOPS_OPERATOR_API_KEY`, not the consumer key. |
| No metrics appear | Confirm `pulseops.observability.enabled=true`, the consumer key matches, and the latest snapshot request is accepted. Historical snapshots are retained for seven days. |
| Diagnosis returns 409 | AI is disabled or diagnosis is otherwise unavailable; configure a provider on Brain Service. A real provider call needs outbound network access and valid credentials. |
| Maven cannot resolve the Starter | Build/install it from this workspace (`cd pulseops-spring-boot-starter && mvn clean install`), or deploy to your configured Maven repository (`mvn clean deploy -Ppublish`). |
| Docker Compose reports a missing database password | Set `PULSEOPS_DB_PASSWORD` in the environment before `docker compose up -d postgres`. |

## Verification commands

```sh
cd pulseops-spring-boot-starter && mvn clean verify
cd ../consumer-verification && mvn clean verify
cd ../brain-service && ./mvnw test
cd ../pulseops-dashboard && npm test && npm run lint && npm run build
```

For supporting/sample modules (`mcp-server`, `order-service`, `payment-service`,
`api-gateway`, `eureka-server`), run `./mvnw clean package` from each module directory
(isolate Eureka tests with `-Deureka.client.enabled=false` or an alternate peer port when a
live Eureka stack is using `8761`).

For a live service-account API check against a running Brain Service, set
`PULSEOPS_BASE_URL` (optional) and `PULSEOPS_OPERATOR_API_KEY`, then run
`./scripts/check-brain-service.sh` from the workspace root. This checks health,
unauthenticated rejection, authenticated service inventory, and action-history access;
it does not perform browser/OIDC login or trigger operational actions.

The Starter and independent consumer use Java 17 / Spring Boot 3.3.4. Sample `order-service`
exposes `GET /api/orders/verify-null-check` as a controlled verification trigger alongside
`/pulseops/chaos` for reproducing `hasCodeFix=true` stack-trace diagnosis without mutating
application data. The dashboard declares Node.js 20.19 or newer.

## Project documentation

- [Security](SECURITY.md) — security boundaries, authentication, and residual risks.
- [Brain Service API](brain-service/API.md), [AI configuration](brain-service/AI_CONFIGURATION.md), [Incident lifecycle](brain-service/INCIDENT_LIFECYCLE.md), and [OIDC / local setup](brain-service/HELP.md).
- [Dashboard guide](pulseops-dashboard/README.md).
- [Starter configuration and behavior](pulseops-spring-boot-starter/README.md).
- [Independent consumer instructions](consumer-verification/README.md).
