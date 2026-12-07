# Incident Lifecycle

## Architecture and design

- Incident persistence extends the `incidents` table with instance identity, sanitized
  detection evidence, diagnosis state, and a durable `incident_events` history table.
- Registered instances require two consecutive failed health polls of the same monitoring
  signal by default (`pulseops.incident.health-failure-threshold`, configurable via
  `PULSEOPS_INCIDENT_HEALTH_FAILURE_THRESHOLD`) before opening a health incident. A
  healthy poll clears that instance's consecutive-failure count.
- Duplicate suppression is scoped by service in the in-process `IncidentRegistry` and
  checked against persisted active incidents; the instance that first crossed threshold
  is recorded as the source.
- Detection-triggered processing stops after evidence collection, AI diagnosis (when
  enabled), and Co-Pilot queueing (when both `autoHealEnabled` and `approvalRequired`
  are enabled); monitoring itself never directly executes restarts or code patches.

## Implemented lifecycle

- Supported monitoring signals include health endpoint failures, heartbeat expiry, and
  runtime heap utilization above 80% (all subject to the consecutive-failure threshold).
  Stale observability metrics alone do not trigger incidents, and raw health bodies,
  logs, credentials, environment variables, and request data are omitted from evidence.
- A healthy replica does not resolve an active incident while another replica still has
  outstanding health failures.
- `OPEN` and `INVESTIGATING` can be acknowledged as `ACKNOWLEDGED`. The lifecycle API can
  manually resolve `OPEN`, `INVESTIGATING`, `ACKNOWLEDGED`, and `ESCALATED`. Recovery
  auto-resolves eligible health incidents; exception and approval/remediation states are
  preserved.
- `incident_events` stores event type, actor category, safe description, and occurrence
  time. Default Hibernate `ddl-auto: update` creates the event table and columns;
  deployments with automatic DDL disabled require an equivalent schema migration.
- The lifecycle DTO API is documented in [`API.md`](API.md) and supports filtered list
  and detail/history reads, acknowledgement, resolution, and on-demand AI diagnosis
  (reserved under a database row lock to prevent duplicate concurrent requests). AI
  output is labeled as a generated hypothesis, not a verified root cause.
- The Product Dashboard provides an Incidents page with status filtering, details,
  evidence, timeline, state transitions, and diagnosis display alongside the Operations
  console.

## Known boundaries and Co-Pilot behavior

- When both `autoHealEnabled` and `approvalRequired` are enabled on a service, new or
  on-demand diagnosed incidents that produce a remediation candidate (including
  `CODE_FIX` proposals with `patchedSnippet` diff previews) enter `AWAITING_APPROVAL` and
  appear in the Co-Pilot approval queue.
- Approving with `DRY_RUN=true` records `DRY_RUN`; approving code patches with
  `DRY_RUN=false` fails closed with `testVerificationStatus=DISABLED_UNSANDBOXED_EXECUTION`
  and `APPROVAL_EXECUTION_FAILED` because unsandboxed source patching and test execution
  remain intentionally disabled.
- Resolving, clearing resolved incidents, rejecting (`REJECTED`), and terminal approval
  outcomes (`DRY_RUN`, `APPROVAL_EXECUTION_FAILED`, `RESOLVED`) clear
  `IncidentRegistry.activeIncidents` so subsequent incidents on the same service can
  trigger without restarting Brain Service.
- During multi-instance failover (such as Docker-to-Systemd), `ServiceHealthPoller`
  probes healthy live sibling replicas and promotes a verified `UP` alternative without
  creating a false service-outage incident, and skips `STOPPED` services or stale
  synthetic `LOCAL_JVM` candidates to preserve `Stopped` state on graceful shutdown.
- Process-local detection counters and in-memory deduplication reset on Brain Service
  restart; latest snapshots remain in-memory while historical snapshots (7 days) and
  operator action history (90 days) persist in PostgreSQL.
