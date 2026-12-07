# Brain Service control-plane API

## Service registration

`POST /api/v1/registry/register` accepts a JSON registration and requires the consumer
`X-PulseOps-Key` header. The body must include a nonblank `serviceName`, `hostIp`,
`runtimeType`, `healthUrl`, and `logsUrl`, with `port` between 1 and 65535. Health and
logs URLs must match the registered host and port and share an origin. Missing or
malformed JSON returns `400 INVALID_REQUEST`; invalid registration fields return
`400 VALIDATION_FAILED`; missing or incorrect consumer keys return `401`.

## Read-only control plane

The versioned read-only control-plane view consolidates registered services and instances
without exposing restart commands:

| Method and path | Result |
|---|---|
| `GET /api/v1/control-plane/services` | Service views with all known instances and an aggregate availability state. |
| `GET /api/v1/control-plane/services/{serviceName}` | One service view; 404 when the service is unknown. |
| `GET /api/v1/control-plane/services/{serviceName}/instances` | Instances ordered by last heartbeat; 404 when the service is unknown. |
| `GET /api/v1/control-plane/instances/{instanceId}` | Consolidated instance overview; 404 when the instance is unknown. |

Routes require an authenticated OIDC session or the service-account key in the
`X-PulseOps-Operator-Key` header. The service-account identity has OPERATOR privileges;
it does not establish an individual human identity. Dashboard users receive
VIEWER/OPERATOR/ADMIN roles from the configured OIDC role claim. See
[`Operator authentication and retention`](#operator-authentication-and-retention) below.

An instance overview includes its service and instance identity, host/IP, port, PID,
runtime/Java metadata, registration state, heartbeat timestamp, health evidence, and
diagnostic availability flags. It includes the latest snapshot timestamp and an
observability state, not metric values. Sensitive launch/restart commands, webhook URLs,
working directories, API keys, and credentials are omitted. Use the operator-authenticated
`GET /api/v1/observability/snapshots/{instanceId}` endpoint to retrieve the latest metrics
snapshot; snapshot ingestion remains consumer-key authenticated. Ingestion requires a
valid versioned snapshot matching a registered `UP` instance with a fresh heartbeat.
Different runtime types of the same service are independent instances; registering one
does not stop another instance that is still sending heartbeats.

## Availability rules

Availability is derived from registration/heartbeat state and health-poll evidence, not
from whether a metrics snapshot exists:

| Availability | Rule |
|---|---|
| `STOPPED` | The instance was explicitly deregistered. |
| `STALE` | Its heartbeat is missing or older than `pulseops.registry.instance-timeout-ms` (30 seconds by default). |
| `UNKNOWN` | Heartbeat is fresh but no recent health-poll result is available. |
| `HEALTHY` | Heartbeat is fresh and the latest recent health probe reported `UP`. |
| `UNHEALTHY` | Heartbeat is fresh and the latest recent health probe reported `DOWN`, `OUT_OF_SERVICE`, or `ERROR`. |
| `UNREACHABLE` | Heartbeat is fresh but the health endpoint could not be reached. |

Health evidence is recent when its check timestamp is within the greater of the instance
timeout or three configured health-poll intervals. Its last known state and timestamp
remain visible even after becoming stale; availability becomes `UNKNOWN` until a new
successful poll. A missing/stale observability snapshot is reported separately as
`MISSING` or `STALE` and never makes an instance unhealthy.

Service availability is aggregated from its instances: any healthy instance makes the
service `HEALTHY`; otherwise unhealthy, unreachable, unknown, and stale states take
precedence in that order. A service with only explicitly stopped instances is `STOPPED`;
a service with no instance records is `UNKNOWN`.

Health-check state and timestamp are stored as nullable columns on the existing instance
record. Hibernate schema update adds these columns in the default deployment. Deployments
that disable automatic schema updates must add nullable `health_checked_at` and
`health_state` columns to `registered_service_instances` before starting the new version.
The latest snapshot cache remains in-memory, while accepted snapshots are also recorded
as durable history for the retention period documented below.

## AI configuration and provider verification

AI diagnosis remains disabled by default and is configured on Brain Service through
deployment environment variables. Consumer applications do not receive model
credentials. See [`AI_CONFIGURATION.md`](AI_CONFIGURATION.md) for supported providers,
environment variables, endpoint constraints, and setup instructions.

| Method and path | Result |
|---|---|
| `GET /api/v1/ai/configuration` | Returns enabled state, provider/model, whether a provider key and custom endpoint are configured, temperature, and timeout values. It never returns the key or endpoint value. |
| `POST /api/v1/ai/configuration/verify` | Makes one minimal real request using the currently configured provider/model and returns success or a sanitized failure category. Disabled AI returns 409; provider failures return 502. |

`GET` requires any authenticated dashboard role, `PUT` requires ADMIN, and
`POST .../verify` requires OPERATOR or ADMIN. OIDC browser requests use the authenticated
session and CSRF token. Service-account API calls use the operator key and receive
OPERATOR-level access. The verification request does not create an incident or invoke
remediation. It is not a provider simulator: success means the configured model returned
text for the verification prompt. Provider response bodies and credentials are omitted
from the response. The service-account key does not identify an individual operator.

## Operator authentication and retention

The dashboard uses OIDC authorization-code login. Configure
`PULSEOPS_OIDC_ENABLED`, `PULSEOPS_OIDC_ISSUER_URI`, `PULSEOPS_OIDC_CLIENT_ID`, and
`PULSEOPS_OIDC_CLIENT_SECRET`. Set `PULSEOPS_OIDC_ROLE_CLAIM` to the claim containing
groups/roles and map values with `PULSEOPS_OIDC_ADMIN_GROUPS`,
`PULSEOPS_OIDC_OPERATOR_GROUPS`, and `PULSEOPS_OIDC_VIEWER_GROUPS`. Missing or
unrecognized role claims are VIEWER. Browser-session mutations require the session CSRF
token returned by `GET /api/v1/auth/session`; the dashboard API client sends it
automatically.

When configured, `PULSEOPS_OPERATOR_API_KEY` authenticates non-browser service-account
requests as `pulseops-service-account` with OPERATOR privileges. It is not a dashboard
login and cannot perform ADMIN-only AI configuration updates or clear-resolved deletion.

| Method and path | Access | Retention and behavior |
|---|---|---|
| `GET /api/v1/observability/history` | VIEWER, OPERATOR, ADMIN | Persistent snapshots; optional `serviceName`, `instanceId`, `from`, and `to` filters; `page` and `limit` pagination. Records older than seven days are purged. |
| `GET /api/v1/action-history` | VIEWER, OPERATOR, ADMIN | Persistent manual-action request and backend outcome records; optional `target`, `page`, and `limit`; records older than 90 days are purged. |
| `PUT /api/v1/ai/configuration` | ADMIN | Updates non-secret provider settings at runtime and persists them. API keys are never accepted or returned; keep credentials in deployment secret management. |

Action history records actor, target, action, HTTP result, and sanitized request/outcome
data. It does not claim independent health verification beyond the backend outcome. The
configured Hibernate schema update creates required tables; deployments with automatic
schema management disabled must provision them before rollout. Retention cleanup runs
through scheduled backend tasks.

## Incident lifecycle API

The lifecycle API returns DTOs rather than JPA entities. OIDC sessions may read as any
dashboard role and may mutate as OPERATOR or ADMIN. Service-account requests use the
operator key and receive OPERATOR privileges.

| Method and path | Result |
|---|---|
| `GET /api/v1/incident-lifecycle/incidents` | Lists incidents, newest first. Optional filters: `status`, `serviceName`, and `instanceId`. |
| `GET /api/v1/incident-lifecycle/incidents/{incidentId}` | Returns the incident summary and persisted lifecycle history. |
| `POST /api/v1/incident-lifecycle/incidents/{incidentId}/acknowledge` | Acknowledges an `OPEN` or `INVESTIGATING` incident. Returns the updated incident detail. |
| `POST /api/v1/incident-lifecycle/incidents/{incidentId}/resolve` | Manually resolves `OPEN`, `INVESTIGATING`, `ACKNOWLEDGED`, or `ESCALATED` incidents. Returns the updated detail. |
| `POST /api/v1/incident-lifecycle/incidents/{incidentId}/diagnose` | Requests and stores one AI diagnosis using the existing Brain Service provider configuration. Returns the updated detail. This does not execute actions. |

List responses contain summaries with `incidentId`, `serviceName`, `instanceId`,
`triggerType`, `severity`, `status`, detection/acknowledgement/resolution timestamps,
detection reason, safe evidence summary, resolution note, and optional diagnosis.
Detail responses have the shape `{"incident": <summary>, "history": [...]}`; history
events contain their type, actor category, description, and timestamp. Diagnosis data
includes an `aiGeneratedHypothesis` flag and must be treated as an AI hypothesis, not a
verified fact.

Supported `status` filters are `OPEN`, `INVESTIGATING`, `ACKNOWLEDGED`,
`AWAITING_APPROVAL`, `REMEDIATION_PENDING`, `APPROVING`, `REMEDIATING`, `ESCALATED`,
`DRY_RUN`, `APPROVAL_EXECUTION_FAILED`, `REJECTED`, and `RESOLVED`. An unknown filter
returns `400 INVALID_STATUS`; invalid lifecycle transitions return `409
INVALID_TRANSITION`; unknown incident IDs return `404`; missing/invalid keys return
`401`. Diagnosis is rejected with `409` when AI is disabled, another diagnosis is
pending, a diagnosis already exists, or the incident is resolved. Provider failures
return a sanitized `502` category; no provider credentials or raw provider response
bodies are included.

Health incidents require two consecutive failures of the same monitoring signal
for an instance by default. Configure the threshold with
`pulseops.incident.health-failure-threshold` or
`PULSEOPS_INCIDENT_HEALTH_FAILURE_THRESHOLD`; a successful health poll clears that
instance's failure count. Service-level deduplication prevents repeated polls or
failing replicas from creating another active incident in one Brain Service process.
Health recovery resolves eligible health incidents, but does not clear exception
incidents or incidents in the existing approval/remediation workflow. A failed
health-endpoint check or expired instance heartbeat is evidence; a stale metrics
snapshot alone does not create an incident.

Incident records, detection evidence, diagnosis, and lifecycle events are stored in the
existing database. The default Brain Service configuration uses Hibernate
`ddl-auto: update` to add the new nullable incident columns and event table; deployments
that disable schema update must provision those additions before upgrade. Evidence is
deliberately summarized: raw health response bodies, logs, environment variables,
credentials, and request payloads are not stored. Latest observability snapshots remain
in-memory and are not linked as historical incident artifacts.

The new lifecycle API does not directly execute remediation actions; however, when both
`autoHealEnabled` and `approvalRequired` are enabled on a service, new or on-demand
diagnosed incidents that yield a remediation candidate (including `CODE_FIX` proposals with
`patchedSnippet` diff previews) transition to `AWAITING_APPROVAL` for operator review.
`/api/v1/incidents/{incidentId}/approve` (subject to server `dry-run`, service allowlist,
and `DISABLED_UNSANDBOXED_EXECUTION` code-patching blocks) and `/reject` record lifecycle
events (`DRY_RUN`, `APPROVAL_EXECUTION_FAILED`, `REJECTED`, or `RESOLVED`) and clear the
in-memory `IncidentRegistry` alongside manual resolve and `DELETE /api/v1/incidents/resolved`.
`DELETE /api/v1/incidents/resolved` is an ADMIN-only destructive operation: it deletes
resolved incident records and their associated lifecycle events; it is not an archive
action. OIDC role checks and service-account privileges are described above. Use TLS and a
trusted network.
