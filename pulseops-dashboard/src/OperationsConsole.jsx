import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  Activity, AlertTriangle, Bot, CheckCircle2, ChevronDown, ChevronRight,
  History, LogOut, RefreshCw, RotateCcw, Server, Settings2, Terminal,
  Trash2, XCircle,
} from 'lucide-react';
import BrandMark from './BrandMark.jsx';
import StatusBadge from './StatusBadge.jsx';
import { canonicalStatus } from './status.js';
import { createControlPlaneClient } from './controlPlaneApi.js';
import {
  extractInstanceMetricBars,
  groupObservabilityMetrics,
  mergeServiceFleet,
  resolveObservabilityStatus,
} from './servicePresentation.js';

const noop = () => {};
const apiClient = createControlPlaneClient();
const NAVIGATION_ITEMS = [
  { id: 'ops-overview', label: 'Overview', icon: Activity },
  { id: 'ops-services', label: 'Services', icon: Server },
  { id: 'ops-metric-history', label: 'Metric history', icon: History },
  { id: 'ops-incidents', label: 'Incidents', icon: AlertTriangle },
  { id: 'ops-action-history', label: 'Action history', icon: History },
  { id: 'ops-ai-configuration', label: 'AI Configuration', icon: Bot },
  { id: 'ops-operations', label: 'Operations', icon: Settings2 },
];

function formatTimestamp(value) {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString();
}

function isResolvedIncident(incident) {
  return String(incident?.status || '').trim().toUpperCase() === 'RESOLVED';
}

function formatVerifiedChaosResult(action, status) {
  if (!status || typeof status !== 'object') {
    throw new Error('Chaos action was accepted, but Brain Service returned no status to verify it.');
  }
  const latencyMs = Number(status.latencyMs);
  const errorRate = Number(status.errorRate);
  const memoryBallastMb = Number(status.memoryBallastMb);
  if (![latencyMs, errorRate, memoryBallastMb].every(Number.isFinite)) {
    throw new Error('Chaos action was accepted, but Brain Service returned incomplete status.');
  }

  const matches = action.type === 'RESET'
    ? latencyMs === 0 && errorRate === 0 && memoryBallastMb === 0
    : action.type === 'LATENCY'
      ? latencyMs === Number(action.value)
      : action.type === 'ERROR'
        ? Math.abs(errorRate - Number(action.value)) < 1e-9
        : action.type === 'MEMORY'
          ? memoryBallastMb >= Number(action.value)
          : false;
  if (!matches) {
    throw new Error(`Brain Service status did not confirm the requested ${action.type} action.`);
  }

  return `Backend verified ${action.type}: ${latencyMs} ms latency, ${Math.round(errorRate * 100)}% errors, ${memoryBallastMb} MB memory ballast.`;
}

function formatVerifiedHealingResult(action, value, result) {
  if (!result || typeof result !== 'object' || result.action !== action) {
    throw new Error('Brain Service did not confirm the requested recovery action.');
  }
  if (action === 'THROTTLE') {
    if (Number(result.maxConcurrentRequests) !== Number(value)) {
      throw new Error('Brain Service response did not confirm the requested traffic limit.');
    }
    return `Backend confirmed traffic limit: ${result.maxConcurrentRequests} concurrent requests.`;
  }
  if (action === 'RESET') {
    if (Number(result.maxConcurrentRequests) !== 1000) {
      throw new Error('Brain Service response did not confirm the default traffic limit was restored.');
    }
    return `Backend confirmed recovery controls reset: ${result.maxConcurrentRequests} concurrent requests.`;
  }
  if (action === 'FLUSH_CACHE') {
    const heapBeforeMb = Number(result.heapBeforeMb);
    const heapAfterMb = Number(result.heapAfterMb);
    if (![heapBeforeMb, heapAfterMb].every(Number.isFinite)) {
      throw new Error('Brain Service response did not include cache-flush heap results.');
    }
    return `Backend FLUSH_CACHE result: heap ${heapBeforeMb} MB before, ${heapAfterMb} MB after.`;
  }
  throw new Error(`Unsupported recovery action: ${action}`);
}

/* ================= SHARED UI COMPONENTS ================= */

function Toggle({ checked, onChange, label, accent = 'indigo', disabled = false, pending = false, serviceName }) {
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

function ConfirmationDialog({ confirmation, error, onCancel, onConfirm, busy }) {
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

function FirstRunHelp({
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

function InstanceDetailsPanel({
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

/* ================= MAIN APP ================= */

export default function OperationsConsole({
  embedded = false,
  onLogout = noop,
  onConnectionStatus = noop,
  role = 'VIEWER',
  operatorName = '',
}) {
  const [showFirstRunHelp, setShowFirstRunHelp] = useState(
    () => localStorage.getItem('pulseops_first_run_help_dismissed') !== 'true',
  );
  const [registryServices, setRegistryServices] = useState([]);
  const [controlPlaneServices, setControlPlaneServices] = useState([]);
  const [snapshotsByInstance, setSnapshotsByInstance] = useState({});
  const [expandedInstances, setExpandedInstances] = useState(() => new Set());
  const [selectedServiceName, setSelectedServiceName] = useState('');
  const [incidents, setIncidents] = useState([]);
  const [incidentDetailsById, setIncidentDetailsById] = useState({});
  const incidentTimelineRequestsRef = useRef(new Map());
  const [aiConfiguration, setAiConfiguration] = useState(null);
  const [aiVerification, setAiVerification] = useState(null);
  const [aiVerifying, setAiVerifying] = useState(false);
  const [aiVerificationError, setAiVerificationError] = useState('');
  const [aiSettingsSaving, setAiSettingsSaving] = useState(false);
  const [aiSettingsError, setAiSettingsError] = useState('');
  const [aiSettingsForm, setAiSettingsForm] = useState(null);
  const [metricHistory, setMetricHistory] = useState([]);
  const [metricHistoryService, setMetricHistoryService] = useState('');
  const [metricHistoryExpanded, setMetricHistoryExpanded] = useState(true);
  const [metricHistoryHasMore, setMetricHistoryHasMore] = useState(false);
  const [metricHistoryLoading, setMetricHistoryLoading] = useState(false);
  const [metricHistoryError, setMetricHistoryError] = useState('');
  const [actionHistory, setActionHistory] = useState([]);
  const [actionHistoryHasMore, setActionHistoryHasMore] = useState(false);
  const [actionHistoryLoading, setActionHistoryLoading] = useState(false);
  const [actionHistoryError, setActionHistoryError] = useState('');
  const [actionHistoryExpanded, setActionHistoryExpanded] = useState(true);
  const [activeNavigation, setActiveNavigation] = useState('ops-overview');
  const [connectionStatus, setConnectionStatus] = useState('connecting');
  const [connectionError, setConnectionError] = useState('');
  const [sectionErrors, setSectionErrors] = useState({
    services: '',
    controlPlane: '',
    incidents: '',
    aiConfiguration: '',
    system: '',
    snapshots: '',
  });
  const [policyErrors, setPolicyErrors] = useState({});
  const [hasLoadedOnce, setHasLoadedOnce] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [systemStatus, setSystemStatus] = useState(null);
  const [chaosService, setChaosService] = useState('');
  const [logs, setLogs] = useState({ serviceName: '', text: '', loading: false });
  const [toast, setToast] = useState('');
  const [lastSync, setLastSync] = useState(null);
  const [clearingResolved, setClearingResolved] = useState(false);
  const [updatingPolicies, setUpdatingPolicies] = useState(() => new Set());
  const [submittedIncidents, setSubmittedIncidents] = useState(() => new Set());
  const [confirmation, setConfirmation] = useState(null);
  const [confirmError, setConfirmError] = useState('');
  const [confirmingAction, setConfirmingAction] = useState(false);
  const canOperate = ['OPERATOR', 'ADMIN'].includes(String(role).toUpperCase());
  const isAdmin = String(role).toUpperCase() === 'ADMIN';

  const activeRefreshRef = useRef(null);
  const activeRefreshManualRef = useRef(false);
  const queuedManualRef = useRef(false);
  const mountedRef = useRef(true);
  const controlPlaneRef = useRef(controlPlaneServices);
  const snapshotsRef = useRef(snapshotsByInstance);
  const snapshotRequestsRef = useRef(new Map());
  const metricHistoryPageRef = useRef(0);
  const actionHistoryPageRef = useRef(0);
  controlPlaneRef.current = controlPlaneServices;
  snapshotsRef.current = snapshotsByInstance;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    document.title = 'PulseOps';
  }, []);

  useEffect(() => {
    if (!selectedServiceName) return undefined;
    const closeOnEscape = (event) => {
      if (event.key === 'Escape') setSelectedServiceName('');
    };
    window.addEventListener('keydown', closeOnEscape);
    return () => window.removeEventListener('keydown', closeOnEscape);
  }, [selectedServiceName]);

  useEffect(() => {
    onConnectionStatus({ status: connectionStatus, lastSync });
  }, [connectionStatus, lastSync, onConnectionStatus]);

  const services = useMemo(
    () => mergeServiceFleet(registryServices, controlPlaneServices),
    [registryServices, controlPlaneServices],
  );
  const hasValidChaosTarget = services.some((service) => service.serviceName === chaosService);

  const loadActionHistory = useCallback(async ({ append = false } = {}) => {
    setActionHistoryLoading(true);
    setActionHistoryError('');
    try {
      const page = append ? actionHistoryPageRef.current : 0;
      const entries = await apiClient.listActionHistory({ page, limit: 100 });
      if (!Array.isArray(entries)) throw new Error('Brain Service returned invalid action history.');
      setActionHistory((current) => append ? [...current, ...entries] : entries);
      actionHistoryPageRef.current = page + 1;
      setActionHistoryHasMore(entries.length === 100);
    } catch (error) {
      setActionHistoryError(error.message || 'Could not load action history.');
    } finally {
      setActionHistoryLoading(false);
    }
  }, []);

  const loadMetricHistory = useCallback(async (serviceName, { append = false } = {}) => {
    setMetricHistoryLoading(true);
    setMetricHistoryError('');
    try {
      const page = append ? metricHistoryPageRef.current : 0;
      const entries = await apiClient.listMetricHistory({ serviceName, page, limit: 100 });
      if (!Array.isArray(entries)) throw new Error('Brain Service returned invalid metric history.');
      setMetricHistory((current) => append ? [...current, ...entries] : entries);
      metricHistoryPageRef.current = page + 1;
      setMetricHistoryHasMore(entries.length === 100);
    } catch (error) {
      setMetricHistoryError(error.message || 'Could not load metric history.');
    } finally {
      setMetricHistoryLoading(false);
    }
  }, []);

  useEffect(() => {
    if (connectionStatus === 'connected') void loadActionHistory();
  }, [connectionStatus, loadActionHistory]);

  const requestSnapshot = useCallback((instanceId) => {
    const activeRequest = snapshotRequestsRef.current.get(instanceId);
    if (activeRequest) return activeRequest;

    const request = apiClient.getSnapshot(instanceId)
      .finally(() => {
        if (snapshotRequestsRef.current.get(instanceId) === request) {
          snapshotRequestsRef.current.delete(instanceId);
        }
      });
    snapshotRequestsRef.current.set(instanceId, request);
    return request;
  }, []);

  const fetchSnapshotForInstance = useCallback(async (instanceId) => {
    setSnapshotsByInstance((prev) => ({
      ...prev,
      [instanceId]: { ...(prev[instanceId] || {}), loading: true, error: '' },
    }));
    try {
      const snapshot = await requestSnapshot(instanceId);
      if (!mountedRef.current) return;
      if (snapshot && typeof snapshot === 'object' && snapshot.metrics) {
        setSnapshotsByInstance((prev) => ({
          ...prev,
          [instanceId]: { loading: false, missing: false, data: snapshot, error: '' },
        }));
      } else {
        setSnapshotsByInstance((prev) => ({
          ...prev,
          [instanceId]: { loading: false, missing: true, data: null, error: '' },
        }));
      }
    } catch (error) {
      if (!mountedRef.current) return;
      if (error.status === 404) {
        setSnapshotsByInstance((prev) => ({
          ...prev,
          [instanceId]: { loading: false, missing: true, data: null, error: '' },
        }));
      } else {
        setSnapshotsByInstance((prev) => ({
          ...prev,
          [instanceId]: {
            loading: false,
            missing: false,
            data: prev[instanceId]?.data || null,
            error: error.message || 'Snapshot request failed',
          },
        }));
      }
    }
  }, [requestSnapshot]);

  const executeRefresh = useCallback(async (manual) => {
    if (mountedRef.current && manual) {
      setRefreshing(true);
    }

    const [regRes, cpRes, incRes, sysRes, aiRes] = await Promise.allSettled([
      apiClient.listRegistryServices(),
      apiClient.listServices(),
      apiClient.listOperationsIncidents(),
      apiClient.getSystemStatus(),
      apiClient.getAiConfiguration(),
    ]);

    if (!mountedRef.current) return;

    const nextSectionErrors = {
      services: '', controlPlane: '', incidents: '', aiConfiguration: '', system: '', snapshots: '',
    };
    let nextRegistry = null;
    let nextControlPlane = controlPlaneRef.current;
    let coreSuccessCount = 0;

    if (regRes.status === 'fulfilled') {
      if (!Array.isArray(regRes.value)) {
        nextSectionErrors.services = 'Brain Service returned an unexpected service list.';
      } else {
        nextRegistry = regRes.value;
        setRegistryServices(nextRegistry);
        coreSuccessCount += 1;
      }
    } else {
      nextSectionErrors.services = regRes.reason?.message || 'Could not load registered services.';
    }

    if (cpRes.status === 'fulfilled') {
      if (Array.isArray(cpRes.value)) {
        nextControlPlane = cpRes.value;
        setControlPlaneServices(nextControlPlane);
      } else {
        nextSectionErrors.controlPlane = 'Unexpected service instance response.';
      }
    } else if (cpRes.reason?.status === 404) {
      nextControlPlane = [];
      setControlPlaneServices([]);
    } else {
      nextSectionErrors.controlPlane = cpRes.reason?.message || 'Could not refresh instance details.';
    }

    if (incRes.status === 'fulfilled') {
      if (!Array.isArray(incRes.value)) {
        nextSectionErrors.incidents = 'Brain Service returned an unexpected incident feed.';
      } else {
        const nextIncidents = incRes.value;
        setIncidents(nextIncidents);
        setSubmittedIncidents((current) => new Set(
          [...current].filter((incidentId) => {
            const incident = nextIncidents.find((item) => item.incidentId === incidentId);
            return incident && incident.awaitingApproval
              && incident.status === 'AWAITING_APPROVAL';
          }),
        ));
        coreSuccessCount += 1;
      }
    } else {
      nextSectionErrors.incidents = incRes.reason?.message || 'Could not load incidents.';
    }

    if (sysRes.status === 'fulfilled') {
      if (sysRes.value) {
        setSystemStatus(sysRes.value);
      } else {
        nextSectionErrors.system = 'Brain Service returned no system status.';
      }
    } else {
      nextSectionErrors.system = sysRes.reason?.message || 'Could not refresh system status.';
    }

    if (aiRes.status === 'fulfilled') {
      if (aiRes.value && typeof aiRes.value.enabled === 'boolean') {
        setAiConfiguration(aiRes.value);
        setAiSettingsForm((current) => current || ({
          enabled: aiRes.value.enabled,
          provider: aiRes.value.provider || 'google-gemini',
          baseUrl: '',
          model: aiRes.value.model || '',
          temperature: aiRes.value.temperature ?? 0,
          connectTimeoutMs: aiRes.value.connectTimeoutMs ?? 10000,
          responseTimeoutMs: aiRes.value.responseTimeoutMs ?? 90000,
        }));
      } else {
        nextSectionErrors.aiConfiguration = 'Brain Service returned an unexpected AI configuration.';
      }
    } else {
      nextSectionErrors.aiConfiguration = aiRes.reason?.message || 'Could not load AI configuration.';
    }

    const mergedForSnapshots = nextRegistry
      ? mergeServiceFleet(nextRegistry, nextControlPlane)
      : mergeServiceFleet([], nextControlPlane);

    if (nextRegistry) {
      setChaosService((current) => (
        mergedForSnapshots.some((service) => service.serviceName === current)
          ? current
          : ''
      ));
    }

    // Fetch latest observability snapshots only for instances that are not STOPPED or known-MISSING
    const pollableInstances = new Map();
    const skippedMissingIds = [];
    mergedForSnapshots.forEach((svc) => {
      (svc.instances || []).forEach((inst) => {
        if (!inst?.instanceId) return;
        const availability = canonicalStatus(inst.availability || inst.rawStatus);
        const obsState = String(inst.diagnostics?.observabilityState || '').toUpperCase();
        if (availability === 'STOPPED' || obsState === 'MISSING') {
          skippedMissingIds.push(inst.instanceId);
        } else {
          pollableInstances.set(inst.instanceId, inst);
        }
      });
    });

    const uniqueInstanceIds = [...pollableInstances.keys()];

    let failedSnapshotCount = 0;
    if (uniqueInstanceIds.length > 0 || skippedMissingIds.length > 0) {
      const snapshotResults = uniqueInstanceIds.length > 0
        ? await Promise.allSettled(
            uniqueInstanceIds.map(async (instanceId) => ({
              instanceId,
              snapshot: await requestSnapshot(instanceId),
            })),
          )
        : [];
      if (mountedRef.current) {
        failedSnapshotCount = snapshotResults.filter(
          (result) => result.status === 'rejected' && result.reason?.status !== 404,
        ).length;
        setSnapshotsByInstance((prev) => {
          const next = { ...prev };
          skippedMissingIds.forEach((instanceId) => {
            if (!next[instanceId] || !next[instanceId].data) {
              next[instanceId] = { loading: false, missing: true, data: null, error: '' };
            } else {
              next[instanceId] = { ...next[instanceId], loading: false };
            }
          });
          snapshotResults.forEach((result, idx) => {
            const instanceId = uniqueInstanceIds[idx];
            if (result.status === 'fulfilled') {
                  const snapshot = result.value.snapshot;
              next[instanceId] = snapshot && typeof snapshot === 'object' && snapshot.metrics
                ? { loading: false, missing: false, data: snapshot, error: '' }
                : { loading: false, missing: true, data: null, error: '' };
            } else if (result.reason?.status === 404) {
              next[instanceId] = { loading: false, missing: true, data: null, error: '' };
            } else {
              next[instanceId] = {
                loading: false,
                missing: false,
                data: prev[instanceId]?.data || null,
                error: result.reason?.message || 'Failed to load metrics snapshot',
              };
            }
          });
          return next;
        });
      }
    }
    if (failedSnapshotCount > 0) {
      nextSectionErrors.snapshots = `Could not refresh metrics for ${failedSnapshotCount} instance${failedSnapshotCount === 1 ? '' : 's'}.`;
    }

    if (!mountedRef.current) return;

    setSectionErrors(nextSectionErrors);

    const anyCoreError = Boolean(nextSectionErrors.services || nextSectionErrors.incidents);
    if (coreSuccessCount > 0 && !anyCoreError) {
      setLastSync(new Date());
      setHasLoadedOnce(true);
      setConnectionStatus('connected');
      setConnectionError(nextSectionErrors.controlPlane || nextSectionErrors.aiConfiguration || '');
      if (manual) {
        const warning = nextSectionErrors.controlPlane || nextSectionErrors.aiConfiguration
          || nextSectionErrors.system || nextSectionErrors.snapshots;
        setToast(warning
          ? `Refreshed with warning: ${warning}`
          : 'Operations data refreshed');
      }
    } else if (coreSuccessCount > 0) {
      setHasLoadedOnce(true);
      setConnectionStatus('connected');
      const partialMessage = [
        nextSectionErrors.services,
        nextSectionErrors.incidents,
        nextSectionErrors.controlPlane,
        nextSectionErrors.aiConfiguration,
        nextSectionErrors.system,
        nextSectionErrors.snapshots,
      ].filter(Boolean).join(' ');
      setConnectionError(partialMessage);
      if (manual) {
        setToast(`Partial refresh issue: ${partialMessage}`);
      }
    } else {
      const failMessage = nextSectionErrors.services || nextSectionErrors.incidents
        || nextSectionErrors.controlPlane || nextSectionErrors.aiConfiguration
        || nextSectionErrors.system || 'Control panel unavailable.';
      setConnectionStatus('disconnected');
      setConnectionError(failMessage);
      if (manual) {
        setToast(`Refresh failed: ${failMessage}`);
      }
    }
  }, [requestSnapshot]);

  const refresh = useCallback(async ({ manual = false, force = false } = {}) => {
    if (activeRefreshRef.current) {
      if (manual && (force || !activeRefreshManualRef.current)) {
        queuedManualRef.current = true;
        setRefreshing(true);
      }
      return activeRefreshRef.current;
    }

    if (manual) {
      setRefreshing(true);
    }

    const promise = (async () => {
      try {
        await executeRefresh(manual);
        while (queuedManualRef.current && mountedRef.current) {
          queuedManualRef.current = false;
          activeRefreshManualRef.current = true;
          await executeRefresh(true);
        }
      } finally {
        activeRefreshRef.current = null;
        activeRefreshManualRef.current = false;
        if (mountedRef.current) {
          setRefreshing(false);
        }
      }
    })();

    activeRefreshManualRef.current = manual;
    activeRefreshRef.current = promise;
    return promise;
  }, [executeRefresh]);

  useEffect(() => {
    const initialRefresh = window.setTimeout(() => {
      void refresh({ manual: false });
    }, 0);
    const timer = setInterval(() => {
      void refresh({ manual: false });
    }, 4000);
    return () => {
      window.clearTimeout(initialRefresh);
      clearInterval(timer);
    };
  }, [refresh]);

  useEffect(() => {
    if (!toast) return undefined;
    const timer = setTimeout(() => setToast(''), 4000);
    return () => clearTimeout(timer);
  }, [toast]);

  useEffect(() => {
    const refreshOperations = () => void refresh({ manual: true });
    window.addEventListener('pulseops:refresh-operations', refreshOperations);
    return () => window.removeEventListener('pulseops:refresh-operations', refreshOperations);
  }, [refresh]);

  const activeCount = useMemo(
    () => incidents.filter((item) => !['RESOLVED', 'REJECTED'].includes(String(item.status || '').toUpperCase())).length,
    [incidents],
  );
  const upCount = useMemo(
    () => services.filter((item) => canonicalStatus(item.status) === 'HEALTHY').length,
    [services],
  );
  const approvalCount = useMemo(
    () => incidents.filter((item) => item.awaitingApproval).length,
    [incidents],
  );
  const totalInstancesCount = useMemo(
    () => services.reduce((acc, svc) => acc + (svc.instances?.length || 0), 0),
    [services],
  );
  const healthyInstancesCount = useMemo(
    () => services.reduce((acc, svc) => acc + (svc.healthyInstances || 0), 0),
    [services],
  );

  const toggleInstanceExpanded = (instanceId) => {
    const willExpand = !expandedInstances.has(instanceId);
    setExpandedInstances((prev) => {
      const next = new Set(prev);
      if (next.has(instanceId)) next.delete(instanceId);
      else next.add(instanceId);
      return next;
    });
    if (willExpand && connectionStatus === 'connected' && !snapshotsRef.current[instanceId]?.loading) {
      void fetchSnapshotForInstance(instanceId);
    }
  };

  const updatePolicy = async (serviceName, field, nextValue, label) => {
    const lockKey = `${serviceName}:${field}`;
    setUpdatingPolicies((current) => new Set(current).add(lockKey));
    setPolicyErrors((prev) => ({ ...prev, [lockKey]: '' }));
    try {
      let updated = await apiClient.updateServicePolicy(serviceName, { [field]: nextValue });
      if (!mountedRef.current) return;
      if (typeof updated?.[field] !== 'boolean') {
        const servicesResponse = await apiClient.listRegistryServices();
        if (!Array.isArray(servicesResponse)) {
          throw new Error('Brain Service returned an unexpected service list while confirming the policy change.');
        }
        updated = servicesResponse.find((service) => service.serviceName === serviceName);
        if (typeof updated?.[field] !== 'boolean') {
          throw new Error(`Brain Service did not confirm the ${label} setting.`);
        }
      }
      const effectiveValue = updated[field];
      await loadActionHistory();
      setRegistryServices((prev) => prev.map((svc) => (
        svc.serviceName === serviceName ? { ...svc, [field]: effectiveValue } : svc
      )));
      setPolicyErrors((prev) => ({ ...prev, [lockKey]: '' }));
      const refreshResult = refresh({ manual: true, force: true });
      const successMessage = `${label} ${effectiveValue ? 'enabled' : 'disabled'} for ${serviceName}`;
      setToast(successMessage);
      void refreshResult.then(() => {
        if (mountedRef.current) setToast(successMessage);
      });
    } catch (error) {
      if (!mountedRef.current) return;
      const msg = `Could not update ${label} for ${serviceName}: ${error.message}`;
      setPolicyErrors((prev) => ({ ...prev, [lockKey]: msg }));
      setToast(msg);
    } finally {
      if (mountedRef.current) {
        setUpdatingPolicies((current) => {
          const next = new Set(current);
          next.delete(lockKey);
          return next;
        });
      }
    }
  };

  const requestConfirmation = (details, run) => {
    setConfirmError('');
    setConfirmation({ ...details, run });
  };

  const closeConfirmation = () => {
    if (confirmingAction) return;
    setConfirmation(null);
    setConfirmError('');
  };

  const confirmPendingAction = async () => {
    if (!confirmation?.run) return;
    const run = confirmation.run;
    setConfirmingAction(true);
    setConfirmError('');
    try {
      await run();
      if (mountedRef.current) {
        setConfirmation(null);
        setConfirmError('');
      }
    } catch (error) {
      if (mountedRef.current) {
        const msg = error?.message || 'Operation failed.';
        setConfirmError(msg);
        setToast(msg);
      }
    } finally {
      if (mountedRef.current) {
        setConfirmingAction(false);
      }
    }
  };

  const triggerChaos = (body) => {
    if (!canOperate || !hasValidChaosTarget) {
      setToast('Select a service before running an operations action.');
      return;
    }
    const target = chaosService;
    const descriptions = {
      LATENCY: 'Adds four seconds of response latency to the selected service.',
      ERROR: `Causes controlled HTTP 500 responses at a ${Math.round(body.value * 100)}% rate.`,
      MEMORY: `Requests a ${body.value} MB memory spike in the selected service.`,
      RESET: 'Clears the active chaos injections from the selected service.',
    };
    requestConfirmation({
      title: body.type === 'RESET' ? 'Reset chaos injections?' : `Run ${body.type.toLowerCase()} fault?`,
      description: descriptions[body.type] || 'This sends a live chaos request to the selected service.',
      target,
      confirmLabel: body.type === 'RESET' ? 'Reset injections' : 'Run fault',
    }, async () => {
      await apiClient.runChaos(target, body);
      const actualStatus = await apiClient.getChaosStatus(target);
      const outcome = formatVerifiedChaosResult(body, actualStatus);
      await loadActionHistory();
      await refresh({ manual: true, force: true });
      setToast(`${target}: ${outcome}`);
    });
  };

  const transitionIncident = (incidentId, serviceName, action) => {
    if (!canOperate) return;
    const actions = {
      acknowledge: {
        title: 'Acknowledge this incident?',
        description: 'Record that this incident has been acknowledged by an operator.',
        confirmLabel: 'Acknowledge',
        success: 'Incident acknowledged',
        run: () => apiClient.acknowledgeIncident(incidentId),
      },
      resolve: {
        title: 'Resolve this incident?',
        description: 'Record this incident as manually resolved in Brain Service.',
        confirmLabel: 'Resolve incident',
        success: 'Incident resolved',
        run: () => apiClient.resolveIncident(incidentId),
      },
      diagnose: {
        title: 'Request an AI diagnosis?',
        description: 'Brain Service will request and persist one diagnosis using its configured AI provider. This does not execute remediation.',
        confirmLabel: 'Request diagnosis',
        success: 'Incident diagnosis recorded',
        run: () => apiClient.diagnoseIncident(incidentId),
      },
    };
    const selectedAction = actions[action];
    if (!selectedAction) return;
    requestConfirmation({
      title: selectedAction.title,
      description: selectedAction.description,
      target: serviceName,
      confirmLabel: selectedAction.confirmLabel,
    }, async () => {
      setSubmittedIncidents((current) => new Set(current).add(incidentId));
      try {
        await selectedAction.run();
        await loadActionHistory();
        await refresh({ manual: true, force: true });
        setToast(selectedAction.success);
      } finally {
        if (mountedRef.current) {
          setSubmittedIncidents((current) => {
            const next = new Set(current);
            next.delete(incidentId);
            return next;
          });
        }
      }
    });
  };

  const verifyAiConfiguration = async () => {
    setAiVerifying(true);
    setAiVerification(null);
    setAiVerificationError('');
    try {
      const requestTimeoutMs = Math.min(
        2_147_483_647,
        Math.max(
          20_000,
          (aiConfiguration?.connectTimeoutMs ?? 10_000)
            + (aiConfiguration?.responseTimeoutMs ?? 90_000)
            + 5_000,
        ),
      );
      const result = await apiClient.verifyAiConfiguration(requestTimeoutMs);
      if (!result || typeof result.success !== 'boolean') {
        throw new Error('Brain Service returned an unexpected provider verification response.');
      }
      setAiVerification(result);
      if (!result.success) {
        setAiVerificationError(result.message || 'The configured AI provider could not be verified.');
      }
    } catch (error) {
      setAiVerificationError(
        error.name === 'AbortError'
          ? 'Provider verification timed out before Brain Service returned a result.'
          : error.message || 'Could not verify the configured AI provider.',
      );
    } finally {
      setAiVerifying(false);
    }
  };

  const saveAiConfiguration = async (event) => {
    event.preventDefault();
    if (!isAdmin || !aiSettingsForm) return;
    setAiSettingsSaving(true);
    setAiSettingsError('');
    try {
      const update = {
        enabled: aiSettingsForm.enabled,
        provider: aiSettingsForm.provider,
        model: aiSettingsForm.model,
        temperature: Number(aiSettingsForm.temperature),
        connectTimeoutMs: Number(aiSettingsForm.connectTimeoutMs),
        responseTimeoutMs: Number(aiSettingsForm.responseTimeoutMs),
        ...(aiSettingsForm.baseUrl.trim() ? { baseUrl: aiSettingsForm.baseUrl.trim() } : {}),
      };
      const result = await apiClient.updateAiConfiguration(update);
      setAiConfiguration(result);
      setAiSettingsForm((current) => ({ ...current, baseUrl: '' }));
      setToast('AI settings saved and applied without changing provider credentials.');
    } catch (error) {
      setAiSettingsError(error.message || 'Could not save AI settings.');
    } finally {
      setAiSettingsSaving(false);
    }
  };

  const toggleIncidentTimeline = async (incidentId, forceReload = false) => {
    const current = incidentDetailsById[incidentId];
    if (current?.open && !forceReload) {
      incidentTimelineRequestsRef.current.delete(incidentId);
      setIncidentDetailsById((previous) => ({
        ...previous,
        [incidentId]: { ...previous[incidentId], open: false },
      }));
      return;
    }
    if (current?.data && !forceReload) {
      setIncidentDetailsById((previous) => ({
        ...previous,
        [incidentId]: { ...previous[incidentId], open: true },
      }));
      return;
    }

    const requestId = Symbol(incidentId);
    incidentTimelineRequestsRef.current.set(incidentId, requestId);
    setIncidentDetailsById((previous) => ({
      ...previous,
      [incidentId]: { open: true, loading: true, data: null, error: '' },
    }));
    try {
      const detail = await apiClient.getIncident(incidentId);
      if (!detail?.incident || !Array.isArray(detail.history)) {
        throw new Error('Brain Service returned an unexpected incident detail.');
      }
      if (incidentTimelineRequestsRef.current.get(incidentId) !== requestId) return;
      setIncidentDetailsById((previous) => ({
        ...previous,
        [incidentId]: { open: true, loading: false, data: detail, error: '' },
      }));
    } catch (error) {
      if (incidentTimelineRequestsRef.current.get(incidentId) !== requestId) return;
      setIncidentDetailsById((previous) => ({
        ...previous,
        [incidentId]: { open: true, loading: false, data: null, error: error.message },
      }));
    }
  };

  const navigateToSection = (sectionId) => {
    setActiveNavigation(sectionId);
    document.getElementById(sectionId)?.scrollIntoView?.({ behavior: 'smooth', block: 'start' });
  };

  const triggerHeal = (action, value) => {
    if (!canOperate || !hasValidChaosTarget) {
      setToast('Select a service before running an operations action.');
      return;
    }
    const target = chaosService;
    const body = value == null ? { action } : { action, value };
    const descriptions = {
      FLUSH_CACHE: 'Requests a cache flush and garbage collection on the selected service.',
      THROTTLE: `Limits the selected service to ${value} concurrent requests.`,
      RESET: 'Clears the manual healing controls on the selected service.',
    };
    requestConfirmation({
      title: `Run ${action.replaceAll('_', ' ').toLowerCase()}?`,
      description: descriptions[action] || 'This sends a live recovery request to the selected service.',
      target,
      confirmLabel: 'Run recovery action',
    }, async () => {
      const result = await apiClient.runHealing(target, body);
      const outcome = formatVerifiedHealingResult(action, value, result);
      await loadActionHistory();
      await refresh({ manual: true, force: true });
      setToast(`${target}: ${outcome}`);
    });
  };

  const openLogs = async (service) => {
    setLogs({ serviceName: service.serviceName, text: '', loading: true });
    try {
      const text = await apiClient.getServiceLogs(service.serviceName);
      setLogs({ serviceName: service.serviceName, text: text || '', loading: false });
    } catch (error) {
      setLogs({ serviceName: service.serviceName, text: `Unable to load logs: ${error.message}`, loading: false });
    }
  };

  const approve = (incidentId, target) => {
    if (!canOperate) return;
    requestConfirmation({
      title: 'Approve and execute remediation?',
      description: 'The Brain Service will execute the pending remediation for this incident. Review the proposed action and target before continuing.',
      target,
      confirmLabel: 'Approve and execute',
    }, async () => {
      setSubmittedIncidents((current) => new Set(current).add(incidentId));
      try {
        await apiClient.approveOperationsIncident(incidentId);
        await loadActionHistory();
        await refresh({ manual: true, force: true });
        setToast('Remediation approved');
      } catch (error) {
        setSubmittedIncidents((current) => {
          const next = new Set(current);
          next.delete(incidentId);
          return next;
        });
        throw error;
      }
    });
  };

  const reject = (incidentId, target) => {
    if (!canOperate) return;
    requestConfirmation({
      title: 'Reject this remediation?',
      description: 'The proposed remediation will not be executed. The incident remains in the feed for review.',
      target,
      confirmLabel: 'Reject remediation',
    }, async () => {
      setSubmittedIncidents((current) => new Set(current).add(incidentId));
      try {
        await apiClient.rejectOperationsIncident(incidentId);
        await loadActionHistory();
        await refresh({ manual: true, force: true });
        setToast('Remediation rejected');
      } catch (error) {
        setSubmittedIncidents((current) => {
          const next = new Set(current);
          next.delete(incidentId);
          return next;
        });
        throw error;
      }
    });
  };

  const sortedIncidents = useMemo(
    () => [...incidents].sort((a, b) => {
      const timeA = new Date(a.detectedAt || a.triggeredAt || 0).getTime() || 0;
      const timeB = new Date(b.detectedAt || b.triggeredAt || 0).getTime() || 0;
      return timeB - timeA;
    }),
    [incidents],
  );
  const resolvedCount = useMemo(
    () => sortedIncidents.filter(isResolvedIncident).length,
    [sortedIncidents],
  );

  const clearResolved = () => {
    if (!isAdmin) return;
    const countToClear = resolvedCount;
    if (countToClear === 0) return;
    requestConfirmation({
      title: 'Clear resolved incidents?',
      description: `This permanently deletes ${countToClear} resolved incident${countToClear === 1 ? '' : 's'} and all associated events/history. This cannot be undone. Active, open, awaiting-approval, and rejected incidents will not be affected.`,
      confirmLabel: `Clear ${countToClear} resolved`,
    }, async () => {
      setClearingResolved(true);
      try {
        await apiClient.clearResolvedOperationsIncidents();
        await loadActionHistory();
        await refresh({ manual: true, force: true });
        setToast(`Cleared ${countToClear} resolved incident${countToClear === 1 ? '' : 's'}`);
      } finally {
        if (mountedRef.current) {
          setClearingResolved(false);
        }
      }
    });
  };

  const hasOperationsData = hasLoadedOnce || services.length > 0 || incidents.length > 0;
  const connectionLabel = connectionStatus === 'connected'
    ? `Connected${lastSync ? ` · ${lastSync.toLocaleTimeString()}` : ''}`
    : connectionStatus === 'connecting'
      ? 'Connecting to local control panel'
      : 'Control panel unavailable';
  const dismissFirstRunHelp = () => {
    localStorage.setItem('pulseops_first_run_help_dismissed', 'true');
    setShowFirstRunHelp(false);
  };

  const isLoadingInitial = connectionStatus === 'connecting' && !hasLoadedOnce;
  const hasAnyBannerError = connectionStatus === 'disconnected'
    || Boolean(sectionErrors.services || sectionErrors.controlPlane || sectionErrors.incidents
      || sectionErrors.aiConfiguration || sectionErrors.system || sectionErrors.snapshots);
  const bannerErrorText = connectionError || sectionErrors.services || sectionErrors.controlPlane
    || sectionErrors.incidents || sectionErrors.aiConfiguration || sectionErrors.system
    || sectionErrors.snapshots;

  /* ================= OPERATIONS VIEW ================= */
  return (
    <div className={`ops-workspace${embedded ? '' : ' ops-workspace-standalone'}`}>
      {!embedded && (
        <aside className="ops-sidebar">
          <div className="ops-sidebar-brand">
            <span className="ops-sidebar-mark"><BrandMark size={20} /></span>
            <span><strong>PulseOps</strong><small>Control panel</small></span>
          </div>
          <p className="ops-sidebar-label">Workspace</p>
          <nav className="ops-sidebar-nav" aria-label="Main navigation">
            {NAVIGATION_ITEMS.map(({ id, label, icon: Icon }) => (
              <button
                type="button"
                key={id}
                className={`ops-sidebar-link${activeNavigation === id ? ' is-active' : ''}`}
                aria-current={activeNavigation === id ? 'page' : undefined}
                onClick={() => navigateToSection(id)}
              >
                <Icon size={16} aria-hidden="true" />
                <span>{label}</span>
                {id === 'ops-incidents' && activeCount > 0 && <small>{activeCount}</small>}
              </button>
            ))}
          </nav>
          <div className="ops-sidebar-footer">
            <div className="ops-sidebar-connection">
              <span className={`ops-sidebar-status is-${connectionStatus}`} />
              <span><strong>PulseOps</strong><small>{connectionLabel}</small></span>
            </div>
          </div>
        </aside>
      )}
      {!embedded && (
        <header className="ops-topbar">
          <div className="ops-topbar-brand">
            <span className="ops-brand-icon" aria-hidden="true"><BrandMark size={20} /></span>
            <div>
              <p className="product-eyebrow">Control panel</p>
              <h1>Operations Console</h1>
            </div>
          </div>
          <div className="ops-heading-actions">
            <span className="ops-operator-identity">{operatorName || 'Operator'} · {role}</span>
            <button
              type="button"
              className="product-button"
              onClick={() => void refresh({ manual: true })}
              disabled={refreshing}
              aria-label="Refresh operations data"
            >
              <RefreshCw size={15} className={refreshing ? 'ops-spin' : ''} />
              {refreshing ? 'Refreshing…' : 'Refresh'}
            </button>
            <button type="button" className="product-button" onClick={onLogout}>
              <LogOut size={15} /> Log out
            </button>
          </div>
        </header>
      )}

      {showFirstRunHelp && (
        <FirstRunHelp
          connectionStatus={connectionStatus}
          connectionError={connectionError}
          systemStatus={systemStatus}
          serviceCount={services.length}
          onDismiss={dismissFirstRunHelp}
        />
      )}

      {hasAnyBannerError && (
        <div className="product-error ops-banner-error" role="alert">
          <AlertTriangle size={18} />
          <div>
            <strong>{connectionStatus === 'disconnected' ? 'Operations data could not be refreshed' : 'Partial data warning'}</strong>
            <p>
              {bannerErrorText || 'The latest request to Brain Service failed.'}
              {hasOperationsData && lastSync ? ` Previously loaded data from ${lastSync.toLocaleTimeString()} is preserved.` : ''}
            </p>
            <div className="product-error-actions">
              <button type="button" className="product-button product-button-small" disabled={refreshing} onClick={() => void refresh({ manual: true })}>
                <RefreshCw size={13} className={refreshing ? 'ops-spin' : ''} /> Retry
              </button>
            </div>
          </div>
        </div>
      )}

      <section id="ops-overview" className="product-kpis ops-summary" aria-label="Operations summary">
        <article className="product-metric-tile ops-kpi-card">
          <span>Registered services</span>
          <strong>{hasOperationsData ? services.length : '—'}</strong>
          <small>{hasOperationsData ? `${totalInstancesCount} registered instance${totalInstancesCount === 1 ? '' : 's'}` : 'Waiting for data'}</small>
        </article>
        <article className="product-metric-tile ops-kpi-card is-positive">
          <span>Healthy services</span>
          <strong>{hasOperationsData ? upCount : '—'}</strong>
          <small>{hasOperationsData ? `${healthyInstancesCount} healthy instance${healthyInstancesCount === 1 ? '' : 's'}` : 'Waiting for data'}</small>
        </article>
        <article className="product-metric-tile ops-kpi-card is-danger">
          <span>Active incidents</span>
          <strong>{hasOperationsData ? activeCount : '—'}</strong>
          <small>{hasOperationsData ? `${incidents.length} total recorded` : 'Waiting for data'}</small>
        </article>
        <article className="product-metric-tile ops-kpi-card is-warning">
          <span>Awaiting approval</span>
          <strong>{hasOperationsData ? approvalCount : '—'}</strong>
          <small>Co-Pilot review queue</small>
        </article>
      </section>

      <section id="ops-services" className="product-section ops-card-section ops-fleet-section">
        <div className="product-section-heading">
          <div>
            <h2>Service operations</h2>
            <p>Review service health, registered instances, grouped observability metrics, and remediation policy.</p>
          </div>
          <span className="product-count">
            {connectionStatus === 'connected' && lastSync
              ? `Updated ${lastSync.toLocaleTimeString()}`
              : connectionStatus === 'connecting'
                ? 'Syncing…'
                : 'Refresh paused / failed'}
          </span>
        </div>

        {isLoadingInitial ? (
          <div className="ops-state-box" role="status">
            <span className="product-spinner" />
            <strong>Loading services</strong>
            <span>Fetching registered microservices, instances, and snapshots from Brain Service.</span>
          </div>
        ) : services.length > 0 ? (
          <div className="ops-service-list">
            {services.map((service) => {
              const serviceSelected = selectedServiceName === service.serviceName;
              const instances = service.instances || [];
              const used = Number(service.heapUsedMb);
              const max = Number(service.heapMaxMb);
              const hasHeap = Number.isFinite(used) && Number.isFinite(max) && max > 0;
              const heapPercent = hasHeap ? Math.min(100, Math.round((used / max) * 100)) : 0;
              const autoHealLocked = connectionStatus !== 'connected'
                || !service.hasPolicyControl
                || updatingPolicies.has(`${service.serviceName}:autoHealEnabled`);
              const approvalLocked = connectionStatus !== 'connected'
                || !service.hasPolicyControl
                || updatingPolicies.has(`${service.serviceName}:approvalRequired`);
              const policyError = [
                policyErrors[`${service.serviceName}:autoHealEnabled`],
                policyErrors[`${service.serviceName}:approvalRequired`],
              ].filter(Boolean).join(' ');

              return (
                <div className="ops-service-list-entry" key={service.serviceName}>
                <article className="ops-service-card ops-service-card-summary">
                  <div className="ops-service-card-header">
                    <div className="ops-service-identity">
                      <div className="ops-service-title-row">
                        <button
                          type="button"
                          className="ops-service-expand"
                          aria-haspopup="dialog"
                          aria-expanded={serviceSelected}
                          aria-label={`Open details for ${service.serviceName}`}
                          onClick={() => setSelectedServiceName(service.serviceName)}
                        >
                          {service.serviceName}
                          <ChevronRight size={14} />
                        </button>
                        <StatusBadge status={service.status} domain="health" />
                      </div>
                      <div className="ops-service-summary-meta">
                        <span>{service.hostIp || 'Host not reported'}{service.port ? `:${service.port}` : ''}</span>
                        <span>·</span>
                        <span>{service.runtimeType || 'Runtime not reported'}</span>
                        <span>·</span>
                        <span>{instances.length} instance{instances.length === 1 ? '' : 's'} · {service.healthyInstances} healthy</span>
                      </div>
                    </div>
                  </div>
                </article>

                {serviceSelected && createPortal(
                  <div
                    className="ops-workspace ops-service-overlay"
                    onMouseDown={(event) => {
                      if (event.target === event.currentTarget) setSelectedServiceName('');
                    }}
                  >
                    <section
                      className="ops-service-detail-dialog"
                      role="dialog"
                      aria-modal="true"
                      aria-labelledby="ops-service-detail-title"
                    >
                      <header className="ops-service-detail-header">
                        <div>
                          <span className="ops-panel-label">Service details</span>
                          <div className="ops-service-title-row">
                            <h2 id="ops-service-detail-title">{service.serviceName}</h2>
                            <StatusBadge status={service.status} domain="health" />
                          </div>
                          <div className="ops-service-submeta">
                            <span>{service.hostIp || 'Host not reported'}{service.port ? `:${service.port}` : ''}</span>
                            <span>·</span>
                            <span>{service.runtimeType || 'Runtime not reported'}</span>
                            {service.pid ? <><span>·</span><span>PID {service.pid}</span></> : null}
                          </div>
                        </div>
                        <div className="ops-service-detail-actions">
                          <button
                            type="button"
                            className="product-button product-button-small"
                            disabled={connectionStatus !== 'connected'}
                            onClick={() => void openLogs(service)}
                          >
                            <Terminal size={14} /> View logs
                          </button>
                          <button
                            type="button"
                            className="product-button product-button-small"
                            onClick={() => setSelectedServiceName('')}
                          >
                            Close
                          </button>
                        </div>
                      </header>

                      <div className="ops-service-card-grid">
                        <div className="ops-service-panel">
                          <span className="ops-panel-label">Service JVM &amp; Runtime</span>
                          {hasHeap ? (
                            <div className="ops-heap">
                              <div className="ops-heap-head">
                                <span>{used} / {max} MB</span>
                                <strong>{heapPercent}%</strong>
                              </div>
                              <progress max="100" value={heapPercent} aria-label={`${heapPercent}% JVM heap used`} />
                              <small>{service.activeThreads != null ? `${service.activeThreads} active threads` : 'Threads not reported'}</small>
                            </div>
                          ) : (
                            <p className="ops-unreported-note">
                              Service-level heap not reported.
                              {service.activeThreads > 0 ? ` ${service.activeThreads} active threads.` : ' Expand an instance below for snapshot metrics.'}
                            </p>
                          )}
                        </div>

                        <div className="ops-service-panel">
                          <span className="ops-panel-label">Remediation Policy</span>
                          <div className="ops-policy-controls">
                            <Toggle
                              checked={!!service.autoHealEnabled}
                              onChange={(value) => void updatePolicy(service.serviceName, 'autoHealEnabled', value, 'Auto-heal')}
                              label="Auto-heal"
                              serviceName={service.serviceName}
                              disabled={autoHealLocked || !canOperate}
                              pending={updatingPolicies.has(`${service.serviceName}:autoHealEnabled`)}
                            />
                            <Toggle
                              checked={!!service.approvalRequired}
                              onChange={(value) => void updatePolicy(service.serviceName, 'approvalRequired', value, 'Co-Pilot approval')}
                              label="Co-Pilot approval"
                              accent="violet"
                              serviceName={service.serviceName}
                              disabled={approvalLocked || !canOperate}
                              pending={updatingPolicies.has(`${service.serviceName}:approvalRequired`)}
                            />
                          </div>
                          {policyError && (
                            <div className="product-inline-error ops-policy-error" role="alert">
                              <AlertTriangle size={14} />
                              <span>{policyError}</span>
                            </div>
                          )}
                        </div>
                      </div>

                      <div className="ops-instances-section">
                        <div className="ops-instances-header">
                          <strong>Instances ({instances.length})</strong>
                          <span>{service.healthyInstances} healthy</span>
                        </div>
                        {instances.length > 0 ? (
                          <div className="po-instance-list">
                            {instances.map((instance) => (
                              <InstanceDetailsPanel
                                key={instance.instanceId}
                                instance={instance}
                                expanded={expandedInstances.has(instance.instanceId)}
                                onToggle={toggleInstanceExpanded}
                                snapshotEntry={snapshotsByInstance[instance.instanceId]}
                                onRetrySnapshot={fetchSnapshotForInstance}
                                connectionStatus={connectionStatus}
                                mode="simple"
                              />
                            ))}
                          </div>
                        ) : (
                          <p className="ops-unreported-note">No instances are currently reported.</p>
                        )}
                      </div>
                      {logs.serviceName === service.serviceName && (
                        <div className="ops-service-logs">
                          <strong>Recent service logs</strong>
                          <pre>{logs.loading ? 'Loading recent logs…' : logs.text || 'No logs available.'}</pre>
                        </div>
                      )}
                    </section>
                  </div>,
                  document.body,
                )}
                </div>
              );
            })}
          </div>
        ) : (
          <div className="ops-state-box">
            <Server size={20} />
            <strong>{sectionErrors.services ? 'Services could not be loaded' : 'No services registered'}</strong>
            <span>{sectionErrors.services ? `${sectionErrors.services} Retry when Brain Service is available.` : 'Services appear here after registering with Brain Service via @EnablePulseOps.'}</span>
          </div>
        )}
      </section>

      <section id="ops-metric-history" className="product-section ops-card-section">
        <div className="product-section-heading">
          <div>
            <h2>Historical metrics</h2>
            <p>Persisted observability snapshots from the last seven days.</p>
          </div>
          <div className="ops-heading-actions">
            <button
              type="button"
              className="product-button product-button-small"
              aria-expanded={metricHistoryExpanded}
              aria-controls="ops-metric-history-content"
              onClick={() => setMetricHistoryExpanded((expanded) => !expanded)}
            >
              {metricHistoryExpanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
              {metricHistoryExpanded ? 'Minimize' : 'Expand'}
            </button>
            <label className="product-select-field">
              Service
              <select value={metricHistoryService} onChange={(event) => setMetricHistoryService(event.target.value)}>
                <option value="">All services</option>
                {services.map((service) => (
                  <option key={service.serviceName} value={service.serviceName}>{service.serviceName}</option>
                ))}
              </select>
            </label>
            <button type="button" className="product-button product-button-small" disabled={metricHistoryLoading || connectionStatus !== 'connected'} onClick={() => void loadMetricHistory(metricHistoryService || undefined)}>
              {metricHistoryLoading ? 'Loading…' : 'Load history'}
            </button>
          </div>
        </div>
        <div id="ops-metric-history-content" hidden={!metricHistoryExpanded}>
          {metricHistoryError && <div className="product-inline-error" role="alert">{metricHistoryError}</div>}
          {metricHistory.length ? (
            <div className="product-table-wrap">
              <table className="product-table">
                <thead><tr><th>Collected</th><th>Service</th><th>Instance</th><th>Metrics</th></tr></thead>
                <tbody>
                  {metricHistory.map((entry, index) => (
                    <tr key={`${entry.instanceId}-${entry.collectedAt}-${index}`}>
                      <td>{formatTimestamp(entry.collectedAt)}</td>
                      <td>{entry.serviceName}</td>
                      <td>{entry.instanceId}</td>
                      <td><code>{Object.entries(entry.metrics || {}).map(([name, value]) => `${name}: ${value}`).join(' · ')}</code></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : !metricHistoryLoading && (
            <div className="ops-state-box"><History size={20} /><strong>No historical metrics loaded</strong><span>Load snapshots to review metric values retained for up to seven days.</span></div>
          )}
          {metricHistoryHasMore && <button type="button" className="product-button product-button-small" disabled={metricHistoryLoading} onClick={() => void loadMetricHistory(metricHistoryService || undefined, { append: true })}>{metricHistoryLoading ? 'Loading…' : 'Load older metrics'}</button>}
        </div>
      </section>

      <section id="ops-operations" className="product-section ops-action-sections ops-actions-section">
        <article className="ops-panel-card">
          <div className="product-section-heading">
            <div>
              <h2>Chaos testing</h2>
              <p>Inject a controlled fault into a service you are authorized to test.</p>
            </div>
          </div>
          <label className="ops-target-field">
            Target service
            <select value={hasValidChaosTarget ? chaosService : ''} onChange={(event) => setChaosService(event.target.value)} disabled={!canOperate || connectionStatus !== 'connected' || !services.length}>
              <option value="">Select a service</option>
              {services.map((service) => <option key={service.serviceName} value={service.serviceName}>{service.serviceName}</option>)}
            </select>
          </label>
          <div className="ops-action-buttons">
            <button type="button" className="product-button ops-danger-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerChaos({ type: 'LATENCY', value: 4000 })}>
              Inject latency <small>+4 seconds</small>
            </button>
            <button type="button" className="product-button ops-danger-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerChaos({ type: 'ERROR', value: 0.3 })}>
              Inject 500 errors <small>30% rate</small>
            </button>
            <button type="button" className="product-button ops-danger-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerChaos({ type: 'MEMORY', value: 128 })}>
              Memory spike <small>+128 MB</small>
            </button>
            <button type="button" className="product-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerChaos({ type: 'RESET', value: 0 })}>
              <RotateCcw size={14} /> Reset injections
            </button>
          </div>
        </article>

        <article className="ops-panel-card">
          <div className="product-section-heading">
            <div>
              <h2>Manual recovery</h2>
              <p>These are live requests; confirm the target and impact before execution.</p>
            </div>
          </div>
          <div className="ops-action-buttons ops-recovery-buttons">
            <button type="button" className="product-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerHeal('FLUSH_CACHE')}>
              Flush cache &amp; GC
            </button>
            <button type="button" className="product-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerHeal('THROTTLE', 5)}>
              Throttle traffic <small>5 concurrent requests</small>
            </button>
            <button type="button" className="product-button" disabled={!canOperate || !hasValidChaosTarget || connectionStatus !== 'connected'} onClick={() => triggerHeal('RESET')}>
              <RotateCcw size={14} /> Reset recovery controls
            </button>
          </div>
          {!hasValidChaosTarget && <p className="product-muted ops-target-hint">Choose a target service in Chaos testing to enable recovery actions.</p>}
        </article>
      </section>

      <section id="ops-ai-configuration" className="product-section ops-card-section ops-ai-configuration">
        <div className="product-section-heading">
          <div>
            <h2>AI configuration</h2>
            <p>Read the provider settings configured on Brain Service and verify the live connection.</p>
          </div>
        </div>
        {isLoadingInitial && !aiConfiguration ? (
          <div className="ops-state-box" role="status">
            <span className="product-spinner" />
            <strong>Loading AI configuration</strong>
            <span>Reading the current Brain Service provider configuration.</span>
          </div>
        ) : aiConfiguration ? (
          <div className="ops-ai-configuration-grid">
            <div className="ops-ai-facts">
              <div><span>Diagnosis</span><strong>{aiConfiguration.enabled ? 'Enabled' : 'Disabled'}</strong></div>
              <div><span>Provider</span><strong>{aiConfiguration.provider || 'Not reported'}</strong></div>
              <div><span>Model</span><strong>{aiConfiguration.model || 'Not reported'}</strong></div>
              <div><span>Provider key</span><strong>{aiConfiguration.apiKeyConfigured ? 'Configured' : 'Not configured'}</strong></div>
              <div><span>Custom endpoint</span><strong>{aiConfiguration.customEndpointConfigured ? 'Configured' : 'Not configured'}</strong></div>
              <div><span>Temperature</span><strong>{aiConfiguration.temperature}</strong></div>
              <div><span>Connect timeout</span><strong>{aiConfiguration.connectTimeoutMs} ms</strong></div>
              <div><span>Response timeout</span><strong>{aiConfiguration.responseTimeoutMs} ms</strong></div>
            </div>
            {isAdmin && aiSettingsForm && (
              <form className="ops-ai-settings-form" onSubmit={saveAiConfiguration}>
                <strong>Edit non-secret settings</strong>
                <p>Provider credentials remain in deployment-managed secrets. Blank endpoint keeps the currently configured URL.</p>
                <label><input type="checkbox" checked={aiSettingsForm.enabled} onChange={(event) => setAiSettingsForm((current) => ({ ...current, enabled: event.target.checked }))} /> Enable AI diagnosis</label>
                <label>Provider
                  <select value={aiSettingsForm.provider} onChange={(event) => setAiSettingsForm((current) => ({ ...current, provider: event.target.value }))}>
                    <option value="google-gemini">Google Gemini</option>
                    <option value="openai-compatible">OpenAI-compatible</option>
                  </select>
                </label>
                {aiSettingsForm.provider === 'openai-compatible' && (
                  <label>Endpoint URL
                    <input type="url" value={aiSettingsForm.baseUrl} placeholder={aiConfiguration.customEndpointConfigured ? 'Configured value hidden; blank keeps it' : 'https://provider.example/v1'} onChange={(event) => setAiSettingsForm((current) => ({ ...current, baseUrl: event.target.value }))} />
                  </label>
                )}
                <label>Model
                  <input required maxLength={200} value={aiSettingsForm.model} onChange={(event) => setAiSettingsForm((current) => ({ ...current, model: event.target.value }))} />
                </label>
                <label>Temperature
                  <input required type="number" min="0" max="2" step="0.05" value={aiSettingsForm.temperature} onChange={(event) => setAiSettingsForm((current) => ({ ...current, temperature: event.target.value }))} />
                </label>
                <label>Connect timeout (ms)
                  <input required type="number" min="1" value={aiSettingsForm.connectTimeoutMs} onChange={(event) => setAiSettingsForm((current) => ({ ...current, connectTimeoutMs: event.target.value }))} />
                </label>
                <label>Response timeout (ms)
                  <input required type="number" min="1" value={aiSettingsForm.responseTimeoutMs} onChange={(event) => setAiSettingsForm((current) => ({ ...current, responseTimeoutMs: event.target.value }))} />
                </label>
                {aiSettingsError && <p className="product-form-error" role="alert">{aiSettingsError}</p>}
                <button type="submit" className="product-button product-button-primary" disabled={aiSettingsSaving || connectionStatus !== 'connected'}>{aiSettingsSaving ? 'Saving…' : 'Save AI settings'}</button>
              </form>
            )}
            <div className="ops-ai-verification">
              <strong>Provider verification</strong>
              <p>This sends the Brain Service's minimal verification request using its configured provider. Credentials and provider response content are not shown.</p>
              <button
                type="button"
                className="product-button product-button-primary ops-ai-verify-button"
                onClick={() => void verifyAiConfiguration()}
                disabled={!isAdmin || aiVerifying || connectionStatus !== 'connected'}
              >
                {aiVerifying ? 'Verifying…' : 'Verify provider connection'}
              </button>
              {!aiConfiguration.enabled && <small>AI diagnosis is disabled; verification will report the configured provider state.</small>}
              {aiVerification && (
                <div className={`ops-ai-result${aiVerification.success ? ' is-success' : ' is-error'}`} role={aiVerification.success ? 'status' : 'alert'}>
                  <strong>{aiVerification.success ? 'Provider verified' : 'Provider verification failed'}</strong>
                  <span>{aiVerification.message}</span>
                  {aiVerification.checkedAt && <small>Checked {formatTimestamp(aiVerification.checkedAt)}</small>}
                </div>
              )}
              {aiVerificationError && !aiVerification && (
                <div className="product-inline-error" role="alert">
                  <AlertTriangle size={14} /><span>{aiVerificationError}</span>
                </div>
              )}
            </div>
          </div>
        ) : (
          <div className="ops-state-box">
            <Bot size={20} />
            <strong>{sectionErrors.aiConfiguration ? 'AI configuration could not be loaded' : 'AI configuration unavailable'}</strong>
            <span>{sectionErrors.aiConfiguration || 'Brain Service has not returned AI configuration.'}</span>
            <button type="button" className="product-button product-button-small" disabled={refreshing} onClick={() => void refresh({ manual: true })}>
              <RefreshCw size={13} className={refreshing ? 'ops-spin' : ''} /> Retry
            </button>
          </div>
        )}
        {aiVerificationError && aiVerification && (
          <div className="product-inline-error" role="alert">
            <AlertTriangle size={14} /><span>{aiVerificationError}</span>
          </div>
        )}
        {sectionErrors.aiConfiguration && aiConfiguration && (
          <div className="product-inline-error" role="alert">
            <AlertTriangle size={14} /><span>{sectionErrors.aiConfiguration} The last successfully loaded configuration is preserved.</span>
          </div>
        )}
      </section>

      <section id="ops-incidents" className="product-section ops-card-section ops-incident-section">
        <div className="product-section-heading ops-incident-section-heading">
          <div>
            <h2>Incident response</h2>
            <p>Persisted diagnoses, remediation outcomes, and approvals from Brain Service.</p>
          </div>
          <div className="ops-incident-tools">
            <span className="product-count">{connectionStatus === 'connected' ? 'Polling every 4 seconds' : 'Polling paused'}</span>
            {isAdmin && <button
              type="button"
              className="product-button product-button-small"
              onClick={clearResolved}
              disabled={clearingResolved || resolvedCount === 0 || connectionStatus !== 'connected'}
            >
              <Trash2 size={13} /> {clearingResolved ? 'Clearing…' : `Clear resolved (${resolvedCount})`}
            </button>}
          </div>
        </div>
        <div className="ops-incident-list">
          {isLoadingInitial ? (
            <div className="ops-state-box" role="status">
              <span className="product-spinner" />
              <strong>Loading incidents</strong>
              <span>Waiting for persisted incident records from Brain Service.</span>
            </div>
          ) : sortedIncidents.length ? sortedIncidents.map((incident) => {
            const diagnosis = incident.diagnosis;
            const confidence = diagnosis?.confidence;
            const remediationAction = incident.remediation?.actionType || incident.pendingAction;
            const remediationOutput = incident.remediation?.output || incident.remediation?.mcpToolOutput || incident.resolutionNote;
            const isSubmitting = submittedIncidents.has(incident.incidentId);
            const lifecycleStatus = String(incident.status || '').toUpperCase();
            const canAcknowledge = canOperate && ['OPEN', 'INVESTIGATING'].includes(lifecycleStatus);
            const canResolve = canOperate && ['OPEN', 'INVESTIGATING', 'ACKNOWLEDGED', 'ESCALATED'].includes(lifecycleStatus);
            const canDiagnose = canOperate && !diagnosis && !incident.diagnosisPending
              && lifecycleStatus !== 'RESOLVED' && aiConfiguration?.enabled;
            return (
              <article className={`ops-incident${incident.awaitingApproval ? ' is-pending' : ''}`} key={incident.id || incident.incidentId}>
                <div className="ops-incident-heading">
                  <div>
                    <strong>{incident.serviceName}</strong>
                    <small>{incident.incidentId} · Detected {formatTimestamp(incident.detectedAt || incident.triggeredAt)}</small>
                  </div>
                  <div className="ops-incident-badges">
                    <span className={`ops-severity ops-severity-${String(incident.severity || 'unknown').toLowerCase()}`}>
                      {incident.severity || 'Severity not reported'}
                    </span>
                    <StatusBadge status={incident.status} domain="incident" />
                  </div>
                </div>
                <p className="ops-incident-diagnosis">
                  {diagnosis?.rootCause || incident.detectionReason || 'No diagnosis or detection summary is available.'}
                  {confidence != null ? ` (Confidence: ${Math.round(confidence <= 1 ? confidence * 100 : confidence)}%)` : ''}
                </p>
                <div className="ops-incident-meta">
                  {remediationAction && <span>Action: {remediationAction}</span>}
                  {incident.rootCauseService && <span>Root cause service: {incident.rootCauseService}</span>}
                  {incident.suppressedAsCascade && <span>Suppressed cascade</span>}
                  {incident.resolvedAt && <span>Resolved {formatTimestamp(incident.resolvedAt)}</span>}
                  {incident.testVerificationStatus && (
                    <span>Tests: {String(incident.testVerificationStatus).toLowerCase()}</span>
                  )}
                </div>
                <button
                  type="button"
                  className="ops-timeline-toggle"
                  aria-expanded={Boolean(incidentDetailsById[incident.incidentId]?.open)}
                  onClick={() => void toggleIncidentTimeline(incident.incidentId)}
                >
                  {incidentDetailsById[incident.incidentId]?.open
                    ? <ChevronDown size={14} />
                    : <ChevronRight size={14} />}
                  {incidentDetailsById[incident.incidentId]?.open ? 'Hide timeline' : 'View timeline'}
                </button>
                {incidentDetailsById[incident.incidentId]?.open && (
                  <div className="ops-incident-timeline">
                    {incidentDetailsById[incident.incidentId].loading ? (
                      <div className="ops-timeline-state" role="status">
                        <span className="product-spinner product-spinner-small" /> Loading incident history…
                      </div>
                    ) : incidentDetailsById[incident.incidentId].error ? (
                      <div className="product-inline-error" role="alert">
                        <AlertTriangle size={14} />
                        <span>{incidentDetailsById[incident.incidentId].error}</span>
                        <button
                          type="button"
                          className="product-button product-button-small"
                          onClick={() => void toggleIncidentTimeline(incident.incidentId, true)}
                        >
                          Retry
                        </button>
                      </div>
                    ) : incidentDetailsById[incident.incidentId].data.history.length ? (
                      <ol>
                        {incidentDetailsById[incident.incidentId].data.history.map((event, index) => (
                          <li key={`${event.occurredAt || event.eventType}-${index}`}>
                            <span className="ops-timeline-marker" aria-hidden="true" />
                            <div>
                              <strong>{event.eventType}</strong>
                              <p>{event.description}</p>
                              <small>{event.actorType} · {formatTimestamp(event.occurredAt)}</small>
                            </div>
                          </li>
                        ))}
                      </ol>
                    ) : (
                      <div className="ops-timeline-state">No lifecycle events recorded.</div>
                    )}
                  </div>
                )}
                {(canAcknowledge || canResolve || canDiagnose) && (
                  <div className="ops-lifecycle-actions">
                    {canAcknowledge && (
                      <button
                        type="button"
                        className="product-button product-button-small"
                        disabled={isSubmitting || connectionStatus !== 'connected'}
                        onClick={() => transitionIncident(incident.incidentId, incident.serviceName, 'acknowledge')}
                      >
                        Acknowledge
                      </button>
                    )}
                    {canResolve && (
                      <button
                        type="button"
                        className="product-button product-button-small"
                        disabled={isSubmitting || connectionStatus !== 'connected'}
                        onClick={() => transitionIncident(incident.incidentId, incident.serviceName, 'resolve')}
                      >
                        Resolve
                      </button>
                    )}
                    {canDiagnose && (
                      <button
                        type="button"
                        className="product-button product-button-small"
                        disabled={isSubmitting || connectionStatus !== 'connected'}
                        onClick={() => transitionIncident(incident.incidentId, incident.serviceName, 'diagnose')}
                      >
                        Request AI diagnosis
                      </button>
                    )}
                  </div>
                )}
                {remediationOutput && (
                  <details className="ops-incident-output">
                    <summary>Remediation result</summary>
                    <pre>{remediationOutput}</pre>
                  </details>
                )}
                {incident.awaitingApproval && (
                  <div className="ops-approval-actions">
                    {incident.pendingAction && <strong>Proposed action: {incident.pendingAction}</strong>}
                    {(incident.originalSnippet || incident.patchedSnippet) && (
                      <div className="ops-diff-preview">
                        {incident.originalSnippet && <pre>{incident.originalSnippet}</pre>}
                        {incident.patchedSnippet && <pre className="is-patched">{incident.patchedSnippet}</pre>}
                      </div>
                    )}
                    <div className="ops-approval-buttons">
                      <button type="button" className="product-button ops-approve-button" disabled={!canOperate || isSubmitting || connectionStatus !== 'connected'} onClick={() => approve(incident.incidentId, incident.serviceName)}>
                        <CheckCircle2 size={14} /> {isSubmitting ? 'Submitting…' : 'Approve & execute'}
                      </button>
                      <button type="button" className="product-button ops-reject-button" disabled={!canOperate || isSubmitting || connectionStatus !== 'connected'} onClick={() => reject(incident.incidentId, incident.serviceName)}>
                        {isSubmitting ? 'Submitting…' : 'Reject'}
                      </button>
                    </div>
                  </div>
                )}
                {incident.githubPrUrl && (
                  <a className="ops-pr-link" href={incident.githubPrUrl} target="_blank" rel="noreferrer">View GitHub pull request</a>
                )}
              </article>
            );
          }) : (
            <div className="ops-state-box">
              <CheckCircle2 size={20} />
              <strong>{sectionErrors.incidents ? 'Incidents could not be loaded' : 'No incidents recorded'}</strong>
              <span>{sectionErrors.incidents ? `${sectionErrors.incidents} Retry when Brain Service is available.` : 'Incidents will appear here when Brain Service detects a condition.'}</span>
            </div>
          )}
        </div>
      </section>

      <section id="ops-action-history" className="product-section ops-card-section">
        <div className="product-section-heading">
          <div>
            <h2>Operator action history</h2>
            <p>Authenticated manual actions, requests, outcomes, and status codes retained for 90 days.</p>
          </div>
          <div className="ops-heading-actions">
            <button
              type="button"
              className="product-button product-button-small"
              aria-expanded={actionHistoryExpanded}
              aria-controls="ops-action-history-content"
              onClick={() => setActionHistoryExpanded((expanded) => !expanded)}
            >
              {actionHistoryExpanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
              {actionHistoryExpanded ? 'Minimize' : 'Expand'}
            </button>
            <button type="button" className="product-button product-button-small" disabled={actionHistoryLoading || connectionStatus !== 'connected'} onClick={() => void loadActionHistory()}>
              {actionHistoryLoading ? 'Loading…' : 'Refresh history'}
            </button>
          </div>
        </div>
        <div id="ops-action-history-content" hidden={!actionHistoryExpanded}>
          {actionHistoryError && <div className="product-inline-error" role="alert">{actionHistoryError}</div>}
          {actionHistory.length ? (
            <div className="product-table-wrap">
              <table className="product-table">
                <thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Target</th><th>Result</th><th>Details</th></tr></thead>
                <tbody>
                  {actionHistory.map((entry, index) => (
                    <tr key={`${entry.occurredAt}-${entry.actionType}-${index}`}>
                      <td>{formatTimestamp(entry.occurredAt)}</td>
                      <td>{entry.actor}</td>
                      <td>{entry.actionType}</td>
                      <td>{entry.target}</td>
                      <td>{entry.successful ? `Success (${entry.httpStatus})` : `Failed (${entry.httpStatus})`}</td>
                      <td>
                        <details>
                          <summary>Request and outcome</summary>
                          <strong>Request</strong><pre>{JSON.stringify(entry.request || {}, null, 2)}</pre>
                          <strong>Outcome</strong><pre>{JSON.stringify(entry.outcome || {}, null, 2)}</pre>
                        </details>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : !actionHistoryLoading && (
            <div className="ops-state-box"><History size={20} /><strong>No recorded manual actions</strong><span>Operational actions will appear here with their backend result and acting identity.</span></div>
          )}
          {actionHistoryHasMore && <button type="button" className="product-button product-button-small" disabled={actionHistoryLoading} onClick={() => void loadActionHistory({ append: true })}>{actionHistoryLoading ? 'Loading…' : 'Load older actions'}</button>}
        </div>
      </section>

      {toast && <div className="toast" role="status">{toast}</div>}
      <ConfirmationDialog
        confirmation={confirmation}
        error={confirmError}
        busy={confirmingAction}
        onCancel={closeConfirmation}
        onConfirm={confirmPendingAction}
      />
    </div>
  );
}