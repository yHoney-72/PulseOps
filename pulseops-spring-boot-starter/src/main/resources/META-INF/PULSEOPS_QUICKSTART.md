# PulseOps Quickstart

Welcome! This handbook was generated for **@SERVICE_NAME@**. It records the details of this running application so you can connect it to PulseOps and learn what the dashboard controls do.

| This application | Value |
| --- | --- |
| Service name | `@SERVICE_NAME@` |
| Bound service port | `@SERVICE_PORT@` |
| Detected runtime | `@RUNTIME_TYPE@` |
| PulseOps server URL | `@PULSEOPS_SERVER_URL@` |

The starter writes this file to the application's working directory at startup. It creates a missing file, refreshes a generated copy only while its generated-content checksum is unchanged, and leaves hand-edited or unrecognized files alone. The bound port is used, including the actual port chosen when `server.port=0`.

## 1. The three pieces

PulseOps is a local control plane for your own services:

1. **Your Spring Boot application** runs on its own application port and includes the PulseOps starter.
2. **Brain Service** monitors registered applications and serves both the API and dashboard, normally at [http://localhost:8084](http://localhost:8084).
3. **PostgreSQL** stores the Brain Service's registry, incidents, diagnoses, and remediation audit history.

In the standard local setup these are all on your own computer. The starter sends service metadata and heartbeats to the Brain Service; it does not connect to your application's database or send registration to another developer's machine.

## 2. Add PulseOps to a Spring Boot service

Add the starter dependency:

```xml
<dependency>
    <groupId>io.github.yhoney-72</groupId>
    <artifactId>pulseops-spring-boot-starter</artifactId>
    <version>1.0.0</version>
</dependency>
```

Then enable it on your Spring Boot application:

```java
import com.pulseops.starter.annotation.EnablePulseOps;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnablePulseOps
public class OrdersApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrdersApplication.class, args);
    }
}
```

Give your service a useful name and configure its PulseOps connection in `application.yaml`:

```yaml
spring:
  application:
    name: orders-service
server:
  port: 8080
pulseops:
  enabled: true
  log-buffer-size: 200
  security:
    api-key: ${PULSEOPS_API_KEY:}
  registration:
    host-ip: ""
    heartbeat-interval-ms: 15000
  quickstart:
    enabled: true
```

The starter detects Docker and defaults its Brain Service URL to
`http://host.docker.internal:8084`; local JVM applications default to
`http://127.0.0.1:8084`. Kubernetes and remote deployments must set
`PULSEOPS_SERVER_URL` to their Brain Service address. On Linux, add
`--add-host=host.docker.internal:host-gateway` to `docker run` (or the equivalent
`extra_hosts` entry in Compose).

Start your app as usual. The starter registers the service when Spring is ready, retries registration after failures, and refreshes the registration heartbeat every 15 seconds by default. Configure `pulseops.registration.heartbeat-interval-ms` (minimum 1000) to change the interval. Each running process has a distinct instance ID that remains stable for its registration retries and heartbeat requests. It reports the actual bound port, runtime, Java version/vendor, health URL, log URL, and local launch details. Spring Boot Actuator provides `/actuator/health`; the starter also exposes `/pulseops/runtime`, `/pulseops/logs`, controlled chaos endpoints, and manual healing endpoints. Chaos and healing actions require the separate operator key; the consumer registration key is not sufficient.

The starter auto-configuration is discovered from its packaged `AutoConfiguration.imports` metadata. `@EnablePulseOps` explicitly imports the same configuration for applications that prefer annotation-based activation; it does not create duplicate beans when Boot discovery is also enabled. The current implementation is for Servlet/MVC applications and its starter dependency includes Web MVC and Actuator.

## Observability snapshots

By default, the starter sends a metrics snapshot to Brain Service every 15 seconds after
registration. Configure `pulseops.observability.collection-interval-ms` (minimum 1000) to
change the interval, or set `pulseops.observability.enabled=false` to turn off collection
and `/pulseops/metrics` without disabling service registration. Snapshots include JVM
memory, GC, thread and uptime measurements; optional CPU/system memory; and aggregate HTTP
request count, duration and status metrics when Micrometer provides them. Unsupported
measurements are omitted. HTTP route/method labels, request/response bodies, environment
variables, credentials and exception messages are not included. Payloads are limited to
128 metric values and 64 KiB and use the registered instance ID plus `X-PulseOps-Key`.
The metrics endpoint and Brain Service snapshot APIs require a configured shared API key.
Non-health Actuator endpoints require `PULSEOPS_METRICS_TOKEN`; health remains public with
details hidden. `/pulseops/chaos` and `/pulseops/heal` require `PULSEOPS_OPERATOR_API_KEY`.
Brain Service holds only the latest snapshot per instance in bounded, in-memory storage;
this is not durable telemetry.

For a locally built starter, run `mvn clean install` from `pulseops-spring-boot-starter` to install `io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0` into your local Maven repository. This does not publish it to a remote repository. Set `pulseops.enabled=false` to turn off registration and `/pulseops/**` routes; the independent Actuator access filter remains active. Set `pulseops.quickstart.enabled=false` if you do not want the quickstart file generated. `pulseops.server-url` must be a valid HTTP(S) base URL without credentials, query, or fragment; `pulseops.log-buffer-size` must be at least 1. See the starter `README.md` for the property reference.

## 3. Start the local control plane

Clone the PulseOps repository if you need the Dashboard, Brain Service, MCP Server, or full source code: **https://github.com/yHoney-72/PulseOps**

**Option A (One-command Docker Compose from repo root):**

```sh
git clone https://github.com/yHoney-72/PulseOps.git
cd PulseOps
cp .env.example .env
# Set your own PULSEOPS_DB_PASSWORD, KEYCLOAK_ADMIN_PASSWORD, PULSEOPS_API_KEY, and PULSEOPS_OPERATOR_API_KEY in .env
docker compose up -d --build
```

This starts PostgreSQL (`5433`), Keycloak (`8086`), MCP Server (`8085`), and Brain Service + Dashboard (`8084`). If your Spring Boot service runs directly on the host machine while Brain Service runs in Docker, set `PULSEOPS_HOST_IP=host.docker.internal` on your service so Brain Service can reach `/actuator/health`.

**Option B (PostgreSQL container + local Maven Brain Service):**

```sh
cd brain-service
docker compose up -d postgres
./mvnw spring-boot:run
```

Then start your Spring Boot service. Open the dashboard at [http://localhost:8084](http://localhost:8084); a service card appears after registration. The PostgreSQL Compose service uses a named local volume and binds its port to loopback.

Brain Service must listen on an interface reachable from Docker consumers. On Linux,
`0.0.0.0` allows host-gateway traffic but exposes the port on every interface, so
restrict port `8084` with a host firewall and use a specific `PULSEOPS_SERVER_ADDRESS`
where possible. Brain Service must also be able to reach the consumer's advertised
health/log URLs; set `PULSEOPS_HOST_IP` if automatic container address detection is
not routable. The same non-empty `PULSEOPS_API_KEY` is required on both sides. The
included Compose file does not start Brain Service itself.

## 4. Your database and configuration

The starter never reads, migrates, or changes your application's database. Brain Service has a separate datasource for PulseOps data. Point it at a PostgreSQL database that you own and control; use a dedicated database and credentials so its incident history remains isolated from your application data.

Brain Service defaults to a local database named `pulseops_brain`. Configure its connection in the **Brain Service process environment**, not in the monitored service:

```text
PULSEOPS_DB_URL=jdbc:postgresql://localhost:5433/pulseops_brain
PULSEOPS_DB_NAME=pulseops_brain
PULSEOPS_DB_USERNAME=pulseops
PULSEOPS_DB_PASSWORD=<your-local-database-password>
```

`PULSEOPS_DB_URL` can point at your own PostgreSQL host; otherwise the database name, username, and password variables are used to form the default local URL. Keep real passwords out of source control. The local Compose database persists in its named volume; back up or remove that volume only according to your own data-retention needs.

## 5. AI models, routers, and keys

**AI diagnosis is off by default.** With AI disabled, local registration, health polling, incidents, and dashboard use do not require a model account. The starter does not use or inherit a platform owner's free or paid model account. If you choose to enable diagnosis, configure a model and API key that you own in the **Brain Service environment**.

For Gemini, for example:

```text
PULSEOPS_AI_ENABLED=true
PULSEOPS_AI_PROVIDER=google-gemini
PULSEOPS_AI_MODEL=gemini-3.5-flash-lite
GEMINI_API_KEY=<your-gemini-api-key>
```

`PULSEOPS_AI_API_KEY` can be used instead of `GEMINI_API_KEY`. For an OpenAI-compatible provider or your own model router, configure all of:

```text
PULSEOPS_AI_ENABLED=true
PULSEOPS_AI_PROVIDER=openai-compatible
PULSEOPS_AI_BASE_URL=https://your-router.example/v1
PULSEOPS_AI_MODEL=<model-name-accepted-by-your-router>
PULSEOPS_AI_API_KEY=<your-router-api-key>
```

These are Brain Service settings; changing the provider, endpoint, or model does not require changing your application's datasource. Model calls require outbound network access to the provider. Keep model keys private and do not put them in this generated quickstart.

Configure distinct keys for consumers, operators, monitoring, and AI:

| Key | Purpose | Where it belongs |
| --- | --- | --- |
| `PULSEOPS_API_KEY` | Authenticates registration and consumer diagnostic requests with `X-PulseOps-Key`. There is no default credential; protected operations fail closed when it is missing. | Set the same non-empty secret in the service and Brain Service environments. A custom `pulseops.security.api-key` in the service is also supported; it must match Brain Service's `PULSEOPS_API_KEY`. |
| `PULSEOPS_OPERATOR_API_KEY` | Authenticates service-side chaos and healing actions with `X-PulseOps-Operator-Key`. It has no default. | Set the same secret in Brain Service and each consumer service that should accept operator actions. A consumer key cannot authorize `/pulseops/chaos` or `/pulseops/heal`. |
| `PULSEOPS_METRICS_TOKEN` | Bearer-token authentication for non-health Actuator endpoints such as Prometheus metrics. Blank values fail closed. | Set the same token in the service process and the Prometheus credentials file. Health remains available with details hidden. |
| `GEMINI_API_KEY` or `PULSEOPS_AI_API_KEY` | Authenticates the Brain Service to the model provider. It is not the registration key. | Brain Service only; provide your own key when opting into AI. |

Never commit any of these secrets. If registration returns `401`, compare the service's configured `pulseops.security.api-key` / `PULSEOPS_API_KEY` with Brain Service's `PULSEOPS_API_KEY`; both sides must send/expect the same value in `X-PulseOps-Key`. Only the operator key may authorize chaos/healing actions.

## 6. Health, diagnosis, and the healing flow

The starter uses Actuator health checks and reports runtime information and recent logs. Brain Service polls registered health endpoints every 10 seconds by default; the dashboard refreshes its service and incident view every four seconds. The starter re-registers every 15 seconds, which acts as the service heartbeat. If a heartbeat stops, Brain Service can mark the service down and investigate it.

The incident flow is: **detect a health problem → collect health/log evidence → (if enabled) ask your configured AI model for a diagnosis → check the deterministic remediation policy → wait for approval or execute an allowed action → verify recovery → record the result**. AI can suggest; it cannot bypass policy. Recovery is based on health verification, not on the model claiming success. When AI is disabled, monitoring still works, but AI diagnosis and model-based recommendations are unavailable.

## 7. Auto-Heal, approval, dry-run, and restart

**Auto-Heal** and **Co-Pilot Approval** are per-service dashboard settings. `pulseops.remediation.dry-run` is a global Brain Service setting and defaults to `true`.

| Auto-Heal | Co-Pilot Approval | Dry-run | Result |
| --- | --- | --- | --- |
| OFF | OFF or ON | Either | Keep monitoring and incident reporting; do not run automatic remediation for this service. |
| ON | OFF | ON | Select and audit an allowed action as a simulation; do not perform the automatic action. |
| ON | ON | ON | Pause in `AWAITING_APPROVAL` for human approval; approval is recorded, but dry-run still prevents the live action. |
| ON | OFF | OFF | Run an allowed automatic action without waiting for approval. |
| ON | ON | OFF | Pause in `AWAITING_APPROVAL`; after approval, run the action if policy permits it. |

To permit live automatic remediation, set `PULSEOPS_REMEDIATION_DRY_RUN=false` in Brain Service. Its `pulseops.remediation.allowed-services` setting can further restrict which registered services are eligible. Disabling Auto-Heal does not disable health checks or incidents.

Dry-run applies to automatic incident remediation only. Dashboard **Chaos** and **Recovery** buttons make live requests to the selected service, even when dry-run is on; use them only against a service you intend to change.

For a restart action, PulseOps uses the registered runtime when policy permits:

| Runtime | What restart means | Requirements and limits |
| --- | --- | --- |
| `LOCAL_JVM` | Restart is disabled for `LOCAL_JVM`; Brain Service never executes registered launch commands. | Operator must restart local JVM processes manually or move to a managed runtime. |
| `DOCKER` | Ask the configured MCP operations service to restart the registered local container. | The MCP service must be enabled, allowlisted, and configured for the exact container. |
| `SYSTEMD` | Run `systemctl restart <service-name>` with no shell evaluation or launch-command fallback. | Brain Service needs permission to manage that systemd unit. |

Arbitrary registration-supplied shell strings (`restartCommand`, `launchCommand`) are never executed, and unsandboxed code patching/test execution remains disabled (`DISABLED_UNSANDBOXED_EXECUTION`). A restart webhook requires HTTPS and an explicit host allowlist. The current local setup does not provide guaranteed recovery for remote fleets or intentional graceful stops. Kubernetes restart requires a correctly configured local `kubectl` context and is outside this beginner local setup. Restart attempts are subject to policy and recovery verification.

## 8. Ports and dashboard tour

The **application port** belongs to your Spring Boot service (`8080` by default; this generated guide shows its actual port). **Port `8084`** belongs to Brain Service and serves the PulseOps API and dashboard. They are separate processes and need separate free ports. Set the service's `pulseops.server-url` (or `PULSEOPS_SERVER_URL`) to the Brain Service URL it can reach.

If `8084` is busy, first identify the listener rather than stopping an unknown process:

```sh
# Linux/macOS
lsof -nP -iTCP:8084 -sTCP:LISTEN
ss -ltnp

# Windows
netstat -ano | findstr :8084
```

You can run Brain Service on a free port, for example:

```sh
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8086
```

Then use `http://localhost:8086` for the dashboard and set `pulseops.server-url` / `PULSEOPS_SERVER_URL` to that same URL for each service. If the **application** port is busy instead, change that app's `server.port`; it does not need to match Brain Service.

The dashboard refreshes automatically and is arranged as follows:

| Dashboard area | What you will find there |
| --- | --- |
| **Header, theme, and Guide** | PulseOps identity, control-plane connection/last-refresh status, manual refresh, and **Guide**. The illustrated switch changes Enterprise Dark Mode and Comic Mode; its choice is saved in browser storage. The first-run banner summarizes connection, AI, automatic-remediation, and health-polling status. |
| **Summary strip** | Total services, services UP, active incidents, and incidents requiring action. These counts summarize the latest dashboard refresh. |
| **Fleet cards and Live Logs** | Service health, host/port, runtime, PID, instances, JVM heap, and thread count. **Auto-Heal** and **Co-Pilot Approval** set per-service policy. **View Live Logs** opens recent logs from that service. |
| **Chaos and Recovery controls** | Select a service, then inject latency, controlled HTTP 500 errors, a memory spike, or reset injected faults. Manual recovery offers cache flush/garbage collection, traffic throttling, and reset. These are live service requests, not dry-run simulations. |
| **AI Incident feed** | Incident severity, status, diagnosis/confidence when available, affected services, proposed action, and recovery result. Inspect the proposal before **Approve & Execute** or **Reject**. **Clear Resolved** removes resolved incidents from the feed. |

## 9. Optional tools and troubleshooting

MCP operations are optional and disabled by default. Enable them only when you have configured the MCP service at `PULSEOPS_MCP_URL` (default `http://localhost:8085`) and intend to use its tools. For a container restart, the MCP service must be able to access the relevant local Docker engine. A GitHub token is needed only by the optional GitHub pull-request workflow.

| Symptom | First check |
| --- | --- |
| Dashboard does not load | Start Brain Service and open its configured URL; default is `http://localhost:8084`. |
| Service is missing | Check `spring.application.name`, the actual app port, `pulseops.server-url`, and that Brain Service can reach the app's health URL. |
| Registration logs show `401` | Match the service and Brain Service `PULSEOPS_API_KEY` / `pulseops.security.api-key`; confirm the `X-PulseOps-Key` header is accepted. |
| Service is shown DOWN | Check `/actuator/health`, container/host network reachability, and whether heartbeats can reach Brain Service. |
| No AI diagnosis appears | AI is off by default. If you opted in, check provider, model/router URL, and your own API key in Brain Service; its status screen only reports configuration and does not make a test model call. |
