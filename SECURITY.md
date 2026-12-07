# PulseOps Security & Safety

## Security boundary

Brain Service separates consumer credentials from operator access:

| Purpose | Configuration | Header | Protected operations |
|---|---|---|---|
| Consumer service authentication | `PULSEOPS_API_KEY` | `X-PulseOps-Key` | Registration, deregistration, heartbeat/telemetry ingestion, service runtime/log/exception/metrics diagnostics |
| Operator access | `PULSEOPS_OPERATOR_API_KEY` | `X-PulseOps-Operator-Key` | Control-plane reads and mutations, AI configuration/verification, incident APIs, registry reads/policy/logs, Operations APIs, and service-side chaos/healing |
| Eureka authentication | `EUREKA_USERNAME` and `EUREKA_PASSWORD` (or mounted config-tree secret) | HTTP Basic | Eureka registry endpoints and non-health Actuator endpoints when enabled |
| Actuator monitoring | `PULSEOPS_METRICS_TOKEN` | `Authorization: Bearer` | Non-health Actuator endpoints, including Prometheus metrics, on starter consumers, API Gateway, Order Service, and Payment Service |

Brain Service consumer and operator keys are blank by default. Starter consumer, operator, and Actuator keys are also blank by default; missing consumer keys are not sent, and protected operations fail closed. Configure distinct random values through the deployment's secret/environment mechanism; do not commit them, expose them through frontend build variables, or log them. Secured Eureka clients receive credentials through the secret `EUREKA_SERVER_URL` environment variable; Spring Cloud strips URI user info from the request target and sends HTTP Basic credentials. Protect that environment variable as a secret. Rotate credentials by replacing deployment secrets, updating clients/Prometheus, and restarting affected services. The dashboard keeps the operator key in page memory only and clears it on disconnect/reload; it does not persist the key in local or session storage.

The keys are shared bearer credentials, not user accounts. PulseOps does not identify individual operators, provide roles, or distinguish read from write permissions. Anyone holding the operator key can access all operator APIs, including the legacy explicit Operations approval route and configured service-side chaos/healing actions. Consumer credentials do not authorize those operator actions.

## Service registry and outbound requests

The consumer key is required for registration/deregistration and service diagnostic routes. Registry read, policy mutation, log-proxy, Brain Service chaos/heal proxy, and Operations routes require the operator key. Brain Service forwards the operator credential—not the consumer credential—to service-side chaos/healing endpoints. Registry responses omit restart commands, webhook URLs, launch commands, working directories, health URLs, and logs URLs.

Registration requires health and logs URLs to use HTTP(S), match the registered `hostIp` and port, and share the same origin. The logs proxy also verifies the health/log origin, does not follow redirects, uses short timeouts, forwards only the consumer key to that registered origin, caps the response at 256 KiB, and returns sanitized proxy errors. Restart webhook destinations require HTTPS and a host in `PULSEOPS_REMEDIATION_ALLOWED_WEBHOOK_HOSTS`; the default allowlist is empty, and the same check is applied again at execution time.

These controls do not replace network egress controls. A consumer holding the shared registration key can still claim a reachable host/IP, and private addresses are necessary for normal service discovery. Restrict consumer-key distribution, keep Brain Service on a trusted network, and use firewall/egress policy to prevent access to cloud metadata and unrelated internal services. Application log content can itself contain sensitive data; only expose the log proxy to trusted operators.

## Remediation safety

Remediation is not triggered by monitoring detection or AI diagnosis. The default `PULSEOPS_REMEDIATION_DRY_RUN=true` and empty `PULSEOPS_REMEDIATION_ALLOWED_SERVICES` both fail safely. A live action requires an operator-approved action, `PULSEOPS_REMEDIATION_DRY_RUN=false`, and an exact service-name entry in the server-side allowlist. Request/decision flags cannot override the server dry-run or allowlist. Service-side chaos and healing actions also require the distinct operator key; the consumer registration key is not accepted for these routes.

PulseOps no longer executes registration-provided `restartCommand` or `launchCommand` strings through a shell. Docker, Kubernetes, and systemd restarts use fixed command forms with validated target names; `LOCAL_JVM` restart is disabled. A webhook is usable only with the HTTPS host allowlist above. Unsandboxed MCP source patching, Maven test execution, and automatic pull-request creation endpoints/tools were removed; authenticated source reading remains available. The explicit Operations approval workflow is retained, but is protected by the operator key and remains subject to server policy.

Legacy approval transitions are not all represented in incident lifecycle history. Shared-key authentication also means service-account approvals cannot be attributed to an individual. Process-local state limitations are documented below.

## Eureka and deployment

Host-run Eureka binds to `127.0.0.1` by default, preserving unauthenticated local development only on loopback. If security is disabled, Eureka refuses to start on a non-loopback address. Compose enables HTTP Basic authentication and keeps Eureka on the `internal: true` network shared with Prometheus, alongside a dedicated bridge network so host-published loopback traffic reaches Eureka without placing Prometheus or PostgreSQL on the same bridge. Apply host egress controls if outbound Eureka network access should be restricted.

The supplied `eureka-server/docker-compose.yml` requires `PULSEOPS_EUREKA_PASSWORD_FILE` and `PULSEOPS_METRICS_TOKEN_FILE` pointing to readable secret files without trailing newlines (readable by UID `65534` for Prometheus). Generate high-entropy URL-safe secrets (at least 32 characters) and keep the host secret directory private (`0700` / `0640`). Host-run Gateway, Order, and Payment Eureka clients read `EUREKA_SERVER_URL` (protect that variable as a secret); MCP metric queries use `EUREKA_SERVICE_URL` and separate `EUREKA_USERNAME`/`EUREKA_PASSWORD` variables. Note that Brain Service's optional `PULSEOPS_EUREKA_URL` identity check does not send Eureka Basic credentials.

Actuator exposure is minimized by configuration: Brain Service and MCP Server expose only `health` and `info`; Eureka, API Gateway, Order Service, and Payment Service expose `health`, `info`, `metrics`, and `prometheus`. Health details are hidden. The starter and API Gateway require `PULSEOPS_METRICS_TOKEN` as a bearer token for non-health Actuator paths; missing tokens deny access. On Eureka, HTTP Basic protects all non-health Actuator and registry routes.

Never commit `.env` files or `secrets/` to source control. Keep local `.env` files owner-only (`0600`), supply production secrets through an approved secret manager, and rotate any development credentials before external deployment.

Brain Service binds to loopback (`127.0.0.1:8084`) by default. If a deployment changes the bind address or places the service behind a proxy, require HTTPS/TLS at the service or trusted reverse proxy, configure `PULSEOPS_SESSION_COOKIE_SECURE=true`, authenticate the proxy-to-service hop, and restrict network reachability. Wildcard controller CORS is disabled; the browser dashboard is intended to use the same origin.

## Remaining limitations

- Service-account keys provide no individual user attribution; use OIDC sessions for named VIEWER/OPERATOR/ADMIN browser actors.
- Loopback-only local Eureka remains unauthenticated for local development convenience; non-loopback binds refuse to start with security disabled. Compose uses HTTP Basic; configure TLS for untrusted or multi-host networks.
- Health/log URLs are constrained to the registered service endpoint but still require trusted consumer-key distribution and network egress controls.
- Actuator bearer tokens are shared credentials; use HTTPS or a trusted private network. Health endpoints intentionally remain public and report status only.
- Latest observability snapshots and some detection/deduplication coordination remain in-memory and process-local; historical metrics (7 days) and operator action history (90 days) persist in PostgreSQL.
- No external penetration test or third-party security audit has been performed. CI runs Gitleaks secret scanning, `npm audit --omit=dev`, and Trivy (`vuln,misconfig`) scans via [`.github/workflows/ci.yml`](.github/workflows/ci.yml).
- Control-plane services (`brain-service`, `mcp-server`) are pinned to the final Spring Boot `3.5.16` and Spring AI `1.0.9` OSS releases with patched Tomcat (`10.1.59`), Jackson (`2.21.7`), PostgreSQL JDBC (`42.7.12`), and Guava (`33.7.2-android`); the 3 remaining upstream CVEs (`CVE-2026-47884`, `CVE-2026-47890` in `spring-webmvc` / unused `XsltView`, and `CVE-2026-35568` in `mcp-core`) require migrating to Spring Boot 4 / Spring Framework 7 / MCP SDK 1.0 and are scoped in [`.trivyignore.yaml`](.trivyignore.yaml) alongside the Spring Boot `3.3.4` compatibility baseline modules.

## Security guardrails summary

- **Authentication & key separation:** Consumer (`X-PulseOps-Key`), operator (`X-PulseOps-Operator-Key`), and Actuator (`Authorization: Bearer`) credentials are separate and fail closed when blank.
- **Registry & SSRF protections:** Health/logs URLs must match the registered host/port origin; log proxying uses bounded timeouts/size without redirects; webhook restarts require HTTPS and an explicit host allowlist.
- **Remediation safety:** `PULSEOPS_REMEDIATION_DRY_RUN=true` and an empty service allowlist are enforced by default. `LOCAL_JVM` restarts and unsandboxed source patching/test execution (`DISABLED_UNSANDBOXED_EXECUTION`) remain disabled fail-closed even if `dry-run=false`.
- **Container & CI checks:** All service Dockerfiles run as non-root (`pulseops`), `pulseops-dashboard` has 0 production `npm audit` vulnerabilities, and CI fails on any leaked secret, Dockerfile misconfiguration, or unreviewed `HIGH`/`CRITICAL` CVE.

## Production deployment hardening

Before exposing PulseOps beyond loopback development:

1. **TLS termination & reverse proxy:** Keep `PULSEOPS_BIND_HOST=127.0.0.1` and terminate HTTPS at a trusted reverse proxy (Nginx, Caddy, Traefik, or cloud ALB). Set `PULSEOPS_SESSION_COOKIE_SECURE=true` and `SERVER_FORWARD_HEADERS_STRATEGY=framework` on Brain Service so session cookies require HTTPS and OAuth2/OIDC callbacks generate `https://` redirect URIs.
2. **Production OIDC / Keycloak:** Replace Keycloak `start-dev` in [`docker-compose.yml`](docker-compose.yml) with `start` behind TLS (`KC_HOSTNAME=https://<idp-domain>`), enforce MFA/strong passwords, configure exact HTTPS callback URI `https://<pulseops-domain>/login/oauth2/code/pulseops`, and disable or restrict fallback shared operator keys where named attribution is required.
3. **Network & egress firewall:** Restrict inbound ports (`5433`, `8084`, `8085`, `8086`, `8761`) to trusted subnets only. Apply outbound egress rules on Brain Service and MCP Server hosts to block cloud metadata endpoints (`169.254.169.254/32`) and unrelated internal CIDR ranges.
4. **Secret rotation & remediation policy:** Inject all database, OIDC, AI, and API credentials via a secret manager (`0600` if file-backed), rotate development keys before launch, and keep `PULSEOPS_REMEDIATION_DRY_RUN=true` until target services are explicitly tested and listed in `PULSEOPS_REMEDIATION_ALLOWED_SERVICES`.
