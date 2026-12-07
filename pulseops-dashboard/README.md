# PulseOps Dashboard

The dashboard is a React/Vite client for the authenticated Brain Service control-plane
API. It presents registered services, per-instance availability, registration and
heartbeat evidence, health checks, and the latest available observability snapshot.
Operations tools are integrated into the same dashboard navigation and layout.

## Run locally

Run Brain Service first, then start the dashboard:

```sh
node --version # Node.js 20.19 or newer
npm ci
PULSEOPS_SERVER_URL=http://127.0.0.1:8084 npm run dev
```

Vite proxies `/api` requests to `PULSEOPS_SERVER_URL`; its existing default is
`http://localhost:8084`. The dashboard uses relative API paths, so the proxy target is
configured by the development server and is not embedded in the production bundle.
Browser sign-in requires Brain Service OIDC configuration and a registered callback URI
of `{baseUrl}/login/oauth2/code/pulseops`. For a different deployment, serve the built
dashboard from Brain Service (same origin) or provide an HTTPS reverse proxy for `/api`
and the OIDC callback.

OIDC establishes a server-side session using an HttpOnly, SameSite=Strict cookie. The
dashboard does not accept a shared key as a login credential or store credentials in
browser storage or built assets. Role claims map users to VIEWER, OPERATOR, or ADMIN;
missing/unrecognized roles default to VIEWER. Session mutations require CSRF protection.
`PULSEOPS_OPERATOR_API_KEY` remains available for service-account API clients and is
not a browser login. Use TLS for remote access, set
`PULSEOPS_SESSION_COOKIE_SECURE=true` behind HTTPS, and restrict network access.

## Dashboard sections and data

- **Overview:** registered service and healthy instance counts, active and
  approval-pending incident counts, and the latest successful refresh time.
- **Services:** merged registry/control-plane services, aggregate availability,
  instance identity, runtime, health evidence, and per-instance latest metrics.
  Expand an instance for grouped metrics and registration/heartbeat details; service
  logs and the two real remediation policy switches remain available.
- **Incidents:** the existing Brain Service incident feed, persisted diagnosis and
  remediation evidence, approval/rejection actions, and an on-demand lifecycle-history
  timeline. Lifecycle acknowledgement, resolution, and AI diagnosis actions are shown
  only when their backend transition is supported.
- **AI configuration:** ADMIN users can update non-secret settings and request provider
  verification. Credentials remain deployment-managed; secrets and endpoint values are
  never returned or written to dashboard assets.
- **Operations:** confirmed live chaos injection and manual healing requests to the
  explicitly selected registered service. Chaos state is checked after each request;
  recovery results display the values returned by Brain Service. Service details list
  every registered instance with its own status.

The dashboard contains no local fleet simulation, fabricated service/incident records,
or demo-only controls. Missing metrics are not synthesized. Latest snapshots and
seven-day metric history are available from Brain Service; manual action history and
backend outcomes are retained for 90 days.

OIDC browser requests use the same-origin HttpOnly session and `credentials: same-origin`.
The shared API client sends the CSRF token returned by the session endpoint on mutations.
Service-account API clients send `X-PulseOps-Operator-Key` directly.

The client uses these Brain Service endpoints:

```text
GET /api/v1/auth/session
DELETE /api/v1/auth/session
GET /api/v1/registry/services
GET /api/v1/control-plane/services
GET /api/v1/control-plane/services/{serviceName}
GET /api/v1/control-plane/services/{serviceName}/instances
GET /api/v1/control-plane/instances/{instanceId}
GET /api/v1/observability/snapshots/{instanceId}
GET /api/v1/observability/history
GET /api/v1/action-history
GET /api/v1/incidents
POST /api/v1/incidents/{incidentId}/approve
POST /api/v1/incidents/{incidentId}/reject
DELETE /api/v1/incidents/resolved
GET /api/v1/registry/services/{serviceName}/logs
PATCH /api/v1/registry/services/{serviceName}/policy
POST /api/v1/chaos/{serviceName}
GET /api/v1/chaos/{serviceName}
POST /api/v1/chaos/{serviceName}/heal
GET /api/v1/system/status
GET /api/v1/ai/configuration
PUT /api/v1/ai/configuration
POST /api/v1/ai/configuration/verify
GET /api/v1/incident-lifecycle/incidents/{incidentId}
POST /api/v1/incident-lifecycle/incidents/{incidentId}/acknowledge
POST /api/v1/incident-lifecycle/incidents/{incidentId}/resolve
POST /api/v1/incident-lifecycle/incidents/{incidentId}/diagnose
```

Services, incidents, system status, and AI settings refresh every 4 seconds; users can
also refresh immediately. Per-instance snapshots load through the same client and a
failed refresh preserves the last successful data. Incident history is fetched on
demand. A missing snapshot does not imply unhealthy service state. The incident feed
uses the existing legacy incident endpoints for remediation review; lifecycle detail
and transitions use the separate DTO-based lifecycle API. See `../brain-service/API.md`
for endpoint contracts, response fields, state rules, and security boundaries.

**Backend contracts and boundaries:** dashboard login uses OIDC and maps the configured
role claim to VIEWER, OPERATOR, or ADMIN; unrecognized claims receive VIEWER. The
dashboard can edit non-secret AI settings through `PUT /api/v1/ai/configuration`, while
provider credentials remain deployment-managed. Metric history is persisted for seven
days and operator action history (including backend outcomes) for 90 days. The browser
does not expose service scale or restart controls. Clearing resolved incidents
permanently deletes the resolved incidents and their associated events; the dashboard
warns before confirmation. A service-account key remains available for API clients and
live integration checks, but it does not replace OIDC user identity.

Authenticated browser E2E against a real identity provider remains a deployment-level
release gate. Local dashboard tests, lint, and build do not claim to verify an external
OIDC provider or live AI provider.

## Build, tests, and embedded assets

```sh
npm test
npm run lint
npm run build
```

Brain Service's Maven `generate-resources` phase runs `npm run build:brain-service`
automatically, replacing `brain-service/src/main/resources/static` with the production
Vite bundle before Maven packages it. Build Brain Service from its own directory with
`./mvnw clean package`; Node.js/npm and the dashboard's installed npm dependencies must
be available. `npm run build:brain-service` remains available for an explicit frontend-only
refresh.
