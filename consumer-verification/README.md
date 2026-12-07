# Independent consumer verification

This is a separate Spring Boot 3.3.4 / Java 17 Servlet application. Its only PulseOps
integration is the Maven dependency and `@EnablePulseOps`; it does not compile against
starter source files or require changes to the starter to launch.

From the workspace root, install the starter and verify the consumer:

```sh
cd pulseops-spring-boot-starter
mvn clean install
cd ../consumer-verification
mvn clean verify
mvn dependency:tree -Dincludes=io.github.yhoney-72:pulseops-spring-boot-starter
```

The starter artifact is `io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0`. `mvn clean
verify` starts a random-port web application, confirms starter beans are available,
captures automatic registration, repeated heartbeat requests, and observability snapshots
at an ephemeral local HTTP fixture, and calls authenticated `/pulseops/runtime` and
`/pulseops/metrics` endpoints. The fixture rejects the first metrics request and verifies
that collection retries while the consumer remains available. It checks the service name,
bound port, host/IP, PID, runtime type, Java metadata, instance ID association, metrics
schema, and API key without consumer-written monitoring or registration code.

The Brain Service registration and authenticated observability APIs are independently
covered by HTTP integration tests using H2. Metrics are associated with a registered
instance and the latest snapshot is available at
`GET /api/v1/observability/snapshots/{instanceId}`; storage is in-memory and bounded, not
durable. For a live manual check, run Brain Service against PostgreSQL (or configure its
H2 test datasource/dialect), then start the packaged consumer with
`--pulseops.server-url=http://127.0.0.1:<brain-port>` and matching
`--pulseops.security.api-key`. Maven resolves the locally installed artifact from
`~/.m2/repository` unless configured otherwise; the install does not publish to a remote
repository.

Brain Service's authenticated control-plane read API consolidates the same registration,
heartbeat, health-poll and snapshot data without requiring additional consumer code:

```text
GET /api/v1/control-plane/services
GET /api/v1/control-plane/services/{serviceName}
GET /api/v1/control-plane/services/{serviceName}/instances
GET /api/v1/control-plane/instances/{instanceId}
```

These are operator-only endpoints; send `X-PulseOps-Operator-Key`, not the consumer
`X-PulseOps-Key`. The consumer key authenticates registration and snapshot submission.
The operator key is used by the dashboard and authorized monitoring clients to read the
control plane and latest snapshots. The instance overview reports registration and
availability state, last heartbeat, latest health-check evidence, and whether health,
runtime, logs, exception, and metrics diagnostics are available. Health state is `UNKNOWN`
until a recent poll exists; an expired heartbeat is `STALE`, and an unavailable endpoint
is `UNREACHABLE`. Missing metrics do not imply unhealthy service state. See
`brain-service/API.md` for the state rules, response contract, and schema-update caveat.

## Running against a live Brain Service

The `verification` profile adds a reversible health indicator (`POST /api/verification/health`)
for end-to-end health incident testing. It is not enabled by default, and control requires
the separate `X-Consumer-Test-Control-Key` header.

1. Start PostgreSQL and Brain Service (`127.0.0.1:8084`).
2. Configure matching `PULSEOPS_API_KEY` and `PULSEOPS_METRICS_TOKEN` in `consumer-verification/.env` (or process env).
3. Start the consumer (`mvn spring-boot:run`, or `--spring.profiles.active=verification` with a test control key to exercise `DOWN`/`UP` incident creation and auto-recovery).

The Starter automates registration, instance identity, heartbeat, runtime collection, and
snapshot submission. Developers must configure a reachable Brain Service URL, a consumer
API key, and a metrics bearer token, and expose a reachable health URL/port. Operators
authenticate to the dashboard via OIDC or use `X-PulseOps-Operator-Key` for automated
API clients.
