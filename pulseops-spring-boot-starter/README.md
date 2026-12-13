# PulseOps Spring Boot Starter

The starter adds PulseOps registration and service-side observability to a Spring Boot **Servlet/MVC** application.

## Compatibility

| Component | Supported / Verified | Notes |
|---|---|---|
| **Language / JDK** | **Java 17+** (17 & 21 verified; 25+ bytecode compatible) | Compiled for Java 17 (`java.net.http.HttpClient`, `HexFormat`). **Java 8 and 11 are not supported.** |
| **Build Tools (Consumer)** | **Maven & Gradle** (Maven 3.8+, Gradle 8.12+ verified) | Resolves cleanly from `mavenCentral()` with no extra repository config. |
| **Spring Boot** | **3.3.4** (verified); **3.0.x – 3.5.x** expected | Uses Spring Boot 3 `AutoConfiguration.imports` and `jakarta.servlet.*`. Other 3.x minor versions are unverified. **Spring Boot 2.x (`javax.*`) and Spring Boot 4.0+ are not supported.** |
| **Web Stack** | **Spring Web MVC (Servlet)** | Requires `jakarta.servlet.*` and `OncePerRequestFilter`. **Reactive-only / WebFlux applications are not supported.** |
| **Logging** | **Logback** (Spring Boot default) | `PulseOpsLogBufferAppender` attaches to Logback (`ch.qos.logback.*`). Log4j2-only apps will skip in-memory log capture. |

## Enable PulseOps

Add the starter dependency and annotate the application class:

```java
@SpringBootApplication
@EnablePulseOps
public class OrdersApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrdersApplication.class, args);
    }
}
```

The starter is also registered through Spring Boot's
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
`@EnablePulseOps` explicitly imports the same auto-configuration through
`@ImportAutoConfiguration`; using both mechanisms does not create duplicate beans.

## Configuration

```yaml
spring:
  application:
    name: orders-service
server:
  port: 8080
pulseops:
  enabled: true
  security:
    api-key: ${PULSEOPS_API_KEY:}
  log-buffer-size: 200
  registration:
    host-ip: ""
  observability:
    enabled: true
    collection-interval-ms: 15000
  quickstart:
    enabled: true
```

| Property | Default | Behavior |
|---|---|---|
| `pulseops.enabled` | `true` | Disables all PulseOps auto-configuration when false, including registration, endpoints, filters, and generated quickstart. |
| `pulseops.server-url` | Runtime detected | Docker uses `http://host.docker.internal:8084`; local JVM/Systemd uses `http://127.0.0.1:8084`. Kubernetes and remote deployments must set `PULSEOPS_SERVER_URL` or this property to the Brain Service address. Must be an HTTP(S) URL with a host and without user-info, query, or fragment. Trailing slashes are removed. |
| `pulseops.security.api-key` | empty | Consumer key sent in `X-PulseOps-Key`. Configure the same non-empty secret on Brain Service and the consumer; no default credential is sent. |
| `pulseops.security.operator-api-key` | empty | Shared operator key sent in `X-PulseOps-Operator-Key` for `/pulseops/chaos` and `/pulseops/heal`; empty disables those operations. |
| `pulseops.security.actuator-token` | empty | Bearer-token authentication is required for non-health `/actuator/**` endpoints; empty denies access. Set `PULSEOPS_METRICS_TOKEN` consistently for monitored services and Prometheus. |
| `pulseops.runtime-type` | detected | Optional runtime override (`LOCAL_JVM`, `DOCKER`, `KUBERNETES`, or `SYSTEMD`). |
| `pulseops.container-name` | detected/empty | Optional container or deployment identity. |
| `pulseops.restart-command` | empty | Optional restart metadata sent to the control plane. Configure only when the control plane is trusted to act on it. |
| `pulseops.restart-webhook-url` | empty | Optional restart webhook metadata sent to the control plane. Configure only when the control plane is trusted to act on it. |
| `pulseops.log-buffer-size` | `200` | Maximum in-memory log lines; values below 1 fail configuration. |
| `pulseops.registration.host-ip` | runtime-dependent | Optional advertised host IP; blank uses automatic runtime-based selection. |
| `pulseops.registration.heartbeat-interval-ms` | `15000` | Interval between registration/heartbeat requests in milliseconds; values below 1000 fail configuration. |
| `pulseops.observability.enabled` | `true` | Enables periodic metrics snapshots and the authenticated `/pulseops/metrics` endpoint. Set false to disable collection and its endpoint without disabling registration. |
| `pulseops.observability.collection-interval-ms` | `15000` | Interval between snapshots; values below 1000 fail configuration. Requests use bounded timeouts and failures are retried at this interval. |
| `pulseops.quickstart.enabled` | `true` | Generates/updates `PULSEOPS_QUICKSTART.md` when the file is unmodified generated content. |

`pulseops.enabled=false` disables registration and the `/pulseops/**` integration while retaining the independent Actuator access filter. The starter's Web MVC and Actuator dependencies provide the Servlet endpoints and `/actuator/health` integration; they are part of the current starter dependency footprint.

Configuration metadata is packaged at `META-INF/spring-configuration-metadata.json` for IDE completion and documentation hints.

## Registration and instance identity

When the application is ready, the starter reads `spring.application.name`, the actual bound
port (`local.server.port`, falling back to `server.port`), host/runtime details, and the
current JVM PID/version/vendor. `pulseops.registration.host-ip` overrides the advertised
IP; otherwise local JVMs advertise loopback and container/runtime environments use host
address detection. A process creates a UUID-based instance ID once and reuses it for every
registration retry, heartbeat, and shutdown deregistration, so concurrent instances of one
service are not merged even when they share a container name.

The starter posts this metadata to `/api/v1/registry/register` with `X-PulseOps-Key`.
Registration is attempted immediately after startup and retried at the configured
`pulseops.registration.heartbeat-interval-ms` interval (15 seconds by default); each
successful request refreshes the control-plane heartbeat. Network and non-success HTTP
responses are logged and retried. On graceful shutdown, the starter stops its scheduler and
posts `/api/v1/registry/deregister` for that same service/instance identity.

The starter detects Docker and uses `http://host.docker.internal:8084`; local JVM
apps use `http://127.0.0.1:8084`. On Linux, add
`--add-host=host.docker.internal:host-gateway` (or Compose `extra_hosts`) to the
consumer. Brain Service must listen on an interface reachable from containers.
Binding to `0.0.0.0` exposes port `8084` on all host interfaces; restrict access
with a firewall or configure a specific `PULSEOPS_SERVER_ADDRESS`. Brain Service
must also reach the consumer's advertised health/log URLs; set `PULSEOPS_HOST_IP`
if automatic container address detection is not routable. The same non-empty
`PULSEOPS_API_KEY` is required on both sides for registration, heartbeats, and
snapshot submission.

For a local Docker consumer, the required application settings are its existing
`spring.application.name` and credentials: `PULSEOPS_API_KEY` (same value in Brain
Service), `PULSEOPS_OPERATOR_API_KEY` (if operator actions are enabled), and
`PULSEOPS_METRICS_TOKEN` (for protected Actuator metrics). The starter detects the
bound application port and runtime; it does not require developers to copy the
application port into PulseOps configuration. On Linux, add the host-gateway alias
to the container and ensure Brain Service can reach the advertised container address.

## Observability snapshots

When enabled, a separate daemon scheduler collects and sends a versioned snapshot to
`POST /api/v1/observability/snapshots` after the service has registered. The request uses
the same `X-PulseOps-Key` and the registered UUID instance ID. `GET /pulseops/metrics`
returns a current snapshot for authenticated local diagnostics.

Snapshots include JVM heap/non-heap bytes, GC count/time when available, thread counts,
process uptime, optional process/system CPU and system memory from the JVM operating-system
MXBean, and aggregate Micrometer `http.server.requests` count/duration/status counts when
that meter is available. CPU values unavailable from the runtime are omitted. HTTP method,
route, and other meter tags are not sent, so metrics do not add customer identifiers or
unbounded cardinality. The metric set is capped at 128 entries and each serialized snapshot
at 64 KiB. `/pulseops/metrics` requires a non-empty `pulseops.security.api-key`; Brain
Service also rejects snapshot upload/read requests if its shared key is missing or does not
match.

The snapshot deliberately excludes environment variables, secrets, request/response
bodies, URL labels, and exception messages. `/pulseops/runtime`, `/pulseops/logs`,
`/pulseops/exceptions`, and `/pulseops/metrics` require the service key. `/pulseops/chaos`
and `/pulseops/heal` require the distinct operator key; a consumer key cannot invoke them.
Non-health Actuator endpoints require the configured bearer token, while health remains
available for service monitoring with details hidden. Brain Service accepts snapshots only
for a registered service instance and keeps the latest per instance in a bounded in-memory cache (up to
1,000 instances, 24-hour retention); the latest-snapshot cache is in-memory while historical
snapshots (7 days) and operator action history (90 days) are persisted by Brain Service.

## Maven & Gradle dependency consumption

The starter coordinates are `io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0`.

### Option A: Consume from Maven Central (no token required)

Add the dependency to your Spring Boot **3.x** (3.3.4 verified), **Java 17+** Servlet/MVC project:

**Maven (`pom.xml`):**
```xml
<dependency>
    <groupId>io.github.yhoney-72</groupId>
    <artifactId>pulseops-spring-boot-starter</artifactId>
    <version>1.0.0</version>
</dependency>
```

**Gradle (`build.gradle` / `build.gradle.kts`):**
```groovy
repositories {
    mavenCentral()
}

dependencies {
    implementation 'io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0'
}
```
```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.yhoney-72:pulseops-spring-boot-starter:1.0.0")
}
```

### Option B: Consume from GitHub Packages

Add the GitHub Packages repository and configure a GitHub Personal Access Token (`read:packages`) in `~/.m2/settings.xml`:

```xml
<repositories>
    <repository>
        <id>github</id>
        <url>https://maven.pkg.github.com/yHoney-72/PulseOps</url>
    </repository>
</repositories>
```

```xml
<settings>
    <servers>
        <server>
            <id>github</id>
            <username>YOUR_GITHUB_USERNAME</username>
            <password>YOUR_GITHUB_READ_PACKAGES_TOKEN</password>
        </server>
    </servers>
</settings>
```

### Option C: Build and install locally

```sh
cd pulseops-spring-boot-starter
mvn clean install
```

Maven resolves the locally installed artifact from `~/.m2/repository` by default. The starter
inherits Spring Boot dependency versions from its `3.3.4` parent; its runtime dependency
graph includes Spring Boot Web MVC, Actuator, and auto-configuration. Test dependencies
are not transitive, and the configuration processor is optional. The build also packages
`-sources.jar` and `-javadoc.jar`.

To publish to **Maven Central** (`central` server in `~/.m2/settings.xml` + GPG key):

```sh
mvn clean deploy -Pcentral -Dgpg.passphrase="YOUR_GPG_PASSPHRASE"
```

To publish to **GitHub Packages** (`github` server with `write:packages` in `~/.m2/settings.xml`):

```sh
mvn clean deploy -Ppublish
```

### Spring Security applications

If the consumer application enables `spring-boot-starter-security`, ensure its
`SecurityFilterChain` permits `/actuator/health` (or your custom
`management.endpoints.web.base-path` health route) and `/pulseops/**` (which already
enforce `X-PulseOps-Key` / `X-PulseOps-Operator-Key` inside the starter endpoints), and
excludes `/pulseops/**` from CSRF if calling `/pulseops/chaos` or `/pulseops/heal`.

The independent `consumer-verification/` project exercises this workflow.

## Build and verification

Run `mvn clean verify` from this directory to test and package the starter. The tests cover Boot auto-configuration discovery, explicit annotation import, disabled modes, non-servlet guard, conditional user-bean overrides, property validation, registration and observability behavior, exception stack-frame extraction, log buffer safety, and the HTTP/security filters.
