import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AlertTriangle, RefreshCw } from 'lucide-react';
import { canonicalStatus } from './status.js';
import { createControlPlaneClient } from './controlPlaneApi.js';
import { mergeServiceFleet } from './servicePresentation.js';
import { OpsNavigationChrome } from './components/ops/OpsNavigationChrome.jsx';
import { ConfirmationDialog, FirstRunHelp } from './components/ops/OpsShared.jsx';
import ServicesTab from './components/ops/ServicesTab.jsx';
import MetricHistoryTab from './components/ops/MetricHistoryTab.jsx';
import OperationsTab from './components/ops/OperationsTab.jsx';
import AiConfigTab from './components/ops/AiConfigTab.jsx';
import IncidentsTab from './components/ops/IncidentsTab.jsx';
import ActionHistoryTab from './components/ops/ActionHistoryTab.jsx';
import {
  formatVerifiedChaosResult,
  formatVerifiedHealingResult,
  isResolvedIncident,
} from './components/ops/opsFormatters.js';

const noop = () => {};
const apiClient = createControlPlaneClient();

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
      <OpsNavigationChrome
        embedded={embedded}
        activeNavigation={activeNavigation}
        activeCount={activeCount}
        connectionStatus={connectionStatus}
        connectionLabel={connectionLabel}
        operatorName={operatorName}
        role={role}
        refreshing={refreshing}
        onNavigate={navigateToSection}
        onRefresh={() => void refresh({ manual: true })}
        onLogout={onLogout}
      />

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

      <ServicesTab
        services={services}
        selectedServiceName={selectedServiceName}
        setSelectedServiceName={setSelectedServiceName}
        connectionStatus={connectionStatus}
        lastSync={lastSync}
        isLoadingInitial={isLoadingInitial}
        sectionError={sectionErrors.services}
        updatingPolicies={updatingPolicies}
        policyErrors={policyErrors}
        canOperate={canOperate}
        updatePolicy={updatePolicy}
        expandedInstances={expandedInstances}
        toggleInstanceExpanded={toggleInstanceExpanded}
        snapshotsByInstance={snapshotsByInstance}
        fetchSnapshotForInstance={fetchSnapshotForInstance}
        openLogs={openLogs}
        logs={logs}
      />

      <MetricHistoryTab
        services={services}
        metricHistory={metricHistory}
        metricHistoryService={metricHistoryService}
        setMetricHistoryService={setMetricHistoryService}
        metricHistoryExpanded={metricHistoryExpanded}
        setMetricHistoryExpanded={setMetricHistoryExpanded}
        metricHistoryHasMore={metricHistoryHasMore}
        metricHistoryLoading={metricHistoryLoading}
        metricHistoryError={metricHistoryError}
        connectionStatus={connectionStatus}
        loadMetricHistory={loadMetricHistory}
      />

      <OperationsTab
        services={services}
        chaosService={chaosService}
        setChaosService={setChaosService}
        hasValidChaosTarget={hasValidChaosTarget}
        canOperate={canOperate}
        connectionStatus={connectionStatus}
        triggerChaos={triggerChaos}
        triggerHeal={triggerHeal}
      />

      <AiConfigTab
        isLoadingInitial={isLoadingInitial}
        aiConfiguration={aiConfiguration}
        isAdmin={isAdmin}
        aiSettingsForm={aiSettingsForm}
        setAiSettingsForm={setAiSettingsForm}
        aiSettingsSaving={aiSettingsSaving}
        aiSettingsError={aiSettingsError}
        saveAiConfiguration={saveAiConfiguration}
        verifyAiConfiguration={verifyAiConfiguration}
        aiVerifying={aiVerifying}
        aiVerification={aiVerification}
        aiVerificationError={aiVerificationError}
        sectionError={sectionErrors.aiConfiguration}
        connectionStatus={connectionStatus}
        refreshing={refreshing}
        onRetry={() => void refresh({ manual: true })}
      />

      <IncidentsTab
        connectionStatus={connectionStatus}
        isAdmin={isAdmin}
        canOperate={canOperate}
        isLoadingInitial={isLoadingInitial}
        sortedIncidents={sortedIncidents}
        resolvedCount={resolvedCount}
        clearingResolved={clearingResolved}
        clearResolved={clearResolved}
        submittedIncidents={submittedIncidents}
        aiConfiguration={aiConfiguration}
        incidentDetailsById={incidentDetailsById}
        toggleIncidentTimeline={toggleIncidentTimeline}
        transitionIncident={transitionIncident}
        approve={approve}
        reject={reject}
        sectionError={sectionErrors.incidents}
      />

      <ActionHistoryTab
        actionHistory={actionHistory}
        actionHistoryHasMore={actionHistoryHasMore}
        actionHistoryLoading={actionHistoryLoading}
        actionHistoryError={actionHistoryError}
        actionHistoryExpanded={actionHistoryExpanded}
        setActionHistoryExpanded={setActionHistoryExpanded}
        connectionStatus={connectionStatus}
        loadActionHistory={loadActionHistory}
      />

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