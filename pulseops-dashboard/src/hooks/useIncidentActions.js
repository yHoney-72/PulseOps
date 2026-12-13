import { useMemo, useRef, useState } from 'react';
import { isResolvedIncident } from '../components/ops/opsFormatters.js';

export function useIncidentActions(apiClient, {
  incidents,
  submittedIncidents,
  setSubmittedIncidents,
  canOperate,
  isAdmin,
  mountedRef,
  requestConfirmation,
  loadActionHistory,
  refresh,
  setToast,
}) {
  const [incidentDetailsById, setIncidentDetailsById] = useState({});
  const [clearingResolved, setClearingResolved] = useState(false);
  const incidentTimelineRequestsRef = useRef(new Map());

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

  return {
    incidentDetailsById,
    submittedIncidents,
    clearingResolved,
    sortedIncidents,
    resolvedCount,
    transitionIncident,
    toggleIncidentTimeline,
    approve,
    reject,
    clearResolved,
  };
}
