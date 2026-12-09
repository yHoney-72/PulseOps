import { useEffect, useMemo } from 'react';
import {
  AlertTriangle, ChevronDown, ChevronRight, RefreshCw, XCircle,
} from 'lucide-react';
import StatusBadge from '../../StatusBadge.jsx';
import {
  extractInstanceMetricBars,
  groupObservabilityMetrics,
  resolveObservabilityStatus,
} from '../../servicePresentation.js';
import { formatTimestamp } from './opsFormatters.js';

export function Toggle({ checked, onChange, label, accent = 'indigo', disabled = false, pending = false, serviceName }) {
  const isAutoHeal = label.toLowerCase().includes('auto-heal');
  const hint = isAutoHeal
    ? 'Enable or pause automatic remediation for this service.'
    : 'Require manual approval before remediation executes.';
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-busy={pending}
      aria-label={serviceName ? `${label} for ${serviceName}` : label}
      title={`${hint}${pending ? ' Updating backend configuration.' : ''}`}
      onClick={() => onChange(!checked)}
      disabled={disabled}
      className={`ops-toggle${disabled ? ' is-disabled' : ''}`}
    >
      <span className={`ops-toggle-track${checked ? ' is-on' : ''}${isAutoHeal ? ' is-auto-heal' : ''}${accent === 'violet' ? ' is-violet' : ''}`}>
        <span />
      </span>
      <span className="ops-toggle-label">
        {label}
        <small>{pending ? 'Updating…' : checked ? 'ON' : 'OFF'}</small>
      </span>
    </button>
  );
}

export function ConfirmationDialog({ confirmation, error, onCancel, onConfirm, busy }) {
  useEffect(() => {
    if (!confirmation) return undefined;
    const closeOnEscape = (event) => {
      if (event.key === 'Escape' && !busy) onCancel();
    };
    window.addEventListener('keydown', closeOnEscape);
    return () => window.removeEventListener('keydown', closeOnEscape);
  }, [busy, confirmation, onCancel]);

  if (!confirmation) return null;
  return (
    <div
      className="ops-confirm-backdrop"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget && !busy) onCancel();
      }}
    >
      <section
        className="ops-confirm-dialog"
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="ops-confirm-title"
        aria-describedby="ops-confirm-description"
      >
        <div className="ops-confirm-icon"><AlertTriangle size={20} /></div>
        <h2 id="ops-confirm-title">{confirmation.title}</h2>
        <p id="ops-confirm-description">{confirmation.description}</p>
        {confirmation.target && <p className="ops-confirm-target">Target: <strong>{confirmation.target}</strong></p>}
        {error && (
          <div className="ops-confirm-error" role="alert">
            <AlertTriangle size={15} />
            <span>{error}</span>
          </div>
        )}
        <div className="ops-confirm-actions">
          <button type="button" className="product-button" onClick={onCancel} disabled={busy}>Cancel</button>
          <button type="button" className="product-button ops-confirm-danger" onClick={onConfirm} disabled={busy}>
            {busy ? 'Working…' : confirmation.confirmLabel}
          </button>
        </div>
      </section>
    </div>
  );
}

export function FirstRunHelp({
  connectionStatus,
  connectionError,
  systemStatus,
  serviceCount,
  onDismiss,
}) {
  const dashboardUrl = systemStatus?.dashboardUrl || 'http://localhost:8084/';
  const provider = systemStatus?.aiProvider === 'google-gemini'
    ? 'Gemini'
    : systemStatus?.aiProvider || 'AI';
  const aiSummary = !systemStatus
    ? 'Status not available'
    : !systemStatus.aiEnabled
      ? 'Disabled; service registration and health checks still work'
      : systemStatus.aiApiKeyConfigured
        ? `${provider} enabled; key configured`
        : `${provider} enabled; API key missing`;
  const remediationSummary = !systemStatus
    ? 'Status not available'
    : systemStatus.remediationDryRun
      ? 'Dry-run ON; automatic actions are simulated'
      : 'Dry-run OFF; allowed actions may run live';
  const connected = connectionStatus === 'connected';
  const helpText = connected
    ? serviceCount > 0
      ? 'Your local control panel is responding. Expand any instance to inspect runtime metrics, or use the switches to configure each service policy.'
      : 'Start a Spring Boot application with pulseops-spring-boot-starter and @EnablePulseOps. It should register here automatically.'
    : connectionStatus === 'connecting'
      ? 'Checking the local control panel. The dashboard API is normally served at http://localhost:8084.'
      : `Cannot reach the local control panel at ${dashboardUrl}${connectionError ? ` (${connectionError})` : ''}. Start Brain Service, then refresh.`;

  return (
    <aside className={`setup-banner ${connected ? 'is-connected' : 'is-disconnected'}`} aria-live="polite">
      <div className="setup-copy">
        <span className="setup-eyebrow">FIRST RUN · LOCAL MACHINE</span>
        <h2>{connected ? 'PulseOps is connected' : 'Connect your local PulseOps'}</h2>
        <p>{helpText}</p>
      </div>
      <div className="setup-details">
        <span><strong>Dashboard</strong><code>{dashboardUrl}</code></span>
        <span><strong>AI / RCA</strong><code>{aiSummary}</code></span>
        <span><strong>Automatic remediation</strong><code>{remediationSummary}</code></span>
        <span><strong>Health polling</strong><code>{systemStatus ? (systemStatus.healthPollingEnabled ? 'ON' : 'OFF') : 'Status not available'}</code></span>
      </div>
      <div className="setup-actions">
        <button type="button" className="setup-dismiss" onClick={onDismiss} aria-label="Dismiss first-run help">
          <XCircle size={17} />
        </button>
      </div>
    </aside>
  );
}

export function InstanceDetailsPanel({
  instance,
  expanded,
  onToggle,
  snapshotEntry,
  onRetrySnapshot,
  connectionStatus,
  mode = 'simple',
}) {
  const obsStatus = resolveObservabilityStatus(instance, snapshotEntry);
  const snapshotData = snapshotEntry?.data || null;
  const metricGroups = useMemo(
    () => groupObservabilityMetrics(snapshotData?.metrics),
    [snapshotData],
  );
  const metricBars = useMemo(
    () => extractInstanceMetricBars(snapshotData?.metrics),
    [snapshotData],
  );
  const endpoint = `${instance.host || instance.hostIp || 'unknown'}${instance.port ? `:${instance.port}` : ''}`;
  const javaInfo = instance.javaVersion
    ? `Java ${instance.javaVersion}${instance.javaVendor ? ` (${instance.javaVendor})` : ''}`
    : 'Not reported';

  return (
    <div className={`po-instance-card po-instance-${mode}${expanded ? ' is-expanded' : ''}`}>
      <div className="po-instance-summary">
        <div className="po-instance-title">
          <strong className="po-instance-endpoint">{endpoint}</strong>
          <span className="po-instance-id">{instance.instanceId}</span>
          {instance.containerName && <span className="po-instance-tag">{instance.containerName}</span>}
        </div>
        <div className="po-instance-badges">
          <StatusBadge status={instance.availability || instance.rawStatus} domain="availability" />
          {instance.diagnostics && (
            <StatusBadge status={obsStatus.badgeStatus} domain={obsStatus.badgeDomain} />
          )}
          <button
            type="button"
            className="po-instance-toggle"
            aria-expanded={expanded}
            aria-label={`${expanded ? 'Collapse' : 'Expand'} details for instance ${instance.instanceId}`}
            onClick={() => onToggle(instance.instanceId)}
          >
            {expanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
            <span>{expanded ? 'Hide details' : 'Details'}</span>
          </button>
        </div>
      </div>

      {expanded && (
        <div className="po-instance-body">
          <div className="po-instance-meta-grid">
            <div>
              <span>Instance ID</span>
              <strong>{instance.instanceId}</strong>
            </div>
            <div>
              <span>Host &amp; port</span>
              <strong>{instance.hostIp || instance.host || 'Not reported'}{instance.port ? `:${instance.port}` : ''}</strong>
            </div>
            <div>
              <span>Runtime &amp; PID</span>
              <strong>{instance.runtimeType || 'Not reported'}{instance.pid ? ` · PID ${instance.pid}` : ''}</strong>
            </div>
            <div>
              <span>Java runtime</span>
              <strong>{javaInfo}</strong>
            </div>
            <div>
              <span>Registration</span>
              <div>{instance.registrationState ? <StatusBadge status={instance.registrationState} domain="registration" /> : <strong>Not reported</strong>}</div>
            </div>
            <div>
              <span>Health probe</span>
              <div className="po-health-probe-cell">
                {instance.health ? (
                  <>
                    <StatusBadge status={instance.health.state} domain="health" />
                    <small>Checked {formatTimestamp(instance.health.checkedAt)}</small>
                  </>
                ) : <strong>Not reported</strong>}
              </div>
            </div>
            <div>
              <span>Last heartbeat</span>
              <strong>{formatTimestamp(instance.lastHeartbeatAt)}</strong>
            </div>
            <div>
              <span>Observability</span>
              <div className="po-health-probe-cell">
                <StatusBadge status={obsStatus.badgeStatus} domain={obsStatus.badgeDomain} />
                {(snapshotData?.collectedAt || instance.diagnostics?.latestSnapshotAt) && (
                  <small>Snapshot {formatTimestamp(snapshotData?.collectedAt || instance.diagnostics?.latestSnapshotAt)}</small>
                )}
              </div>
            </div>
          </div>

          {obsStatus.message && (
            <div className={`po-obs-notice is-${obsStatus.status.toLowerCase()}`} role={obsStatus.status === 'ERROR' ? 'alert' : undefined}>
              <span>{obsStatus.message}</span>
              {(obsStatus.status === 'ERROR' || obsStatus.status === 'STALE' || obsStatus.status === 'MISSING') && (
                <button
                  type="button"
                  className="po-obs-retry"
                  disabled={snapshotEntry?.loading || connectionStatus !== 'connected'}
                  onClick={() => onRetrySnapshot(instance.instanceId)}
                >
                  <RefreshCw size={12} className={snapshotEntry?.loading ? 'ops-spin' : ''} />
                  {snapshotEntry?.loading ? 'Checking…' : 'Refresh metrics'}
                </button>
              )}
            </div>
          )}

          {metricBars.length > 0 && (
            <div className="po-metric-bars">
              {metricBars.map((bar) => (
                <div className="po-metric-bar-item" key={bar.id}>
                  <div className="po-metric-bar-head">
                    <span>{bar.label}</span>
                    <strong>{bar.detail}</strong>
                  </div>
                  <div className="po-metric-bar-track" role="progressbar" aria-valuenow={bar.percent} aria-valuemin={0} aria-valuemax={100} aria-label={bar.label}>
                    <i className={`is-${bar.tone}`} style={{ width: `${bar.percent}%` }} />
                  </div>
                </div>
              ))}
            </div>
          )}

          {metricGroups.length > 0 && (
            <div className="po-metric-sections">
              {metricGroups.map((group) => (
                <section className="po-metric-section" key={group.id}>
                  <h4>{group.title}</h4>
                  <div className="po-metric-tiles">
                    {group.items.map((item) => (
                      <div className="po-metric-tile" key={item.key}>
                        <span>{item.label}</span>
                        <strong>{item.formattedValue}</strong>
                      </div>
                    ))}
                  </div>
                </section>
              ))}
            </div>
          )}
          {snapshotData && metricGroups.length === 0 && (
            <div className="po-obs-empty" role="status">
              This snapshot was collected, but it contains no usable metric values.
            </div>
          )}
        </div>
      )}
    </div>
  );
}
