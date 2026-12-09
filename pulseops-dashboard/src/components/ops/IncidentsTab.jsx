import { AlertTriangle, CheckCircle2, ChevronDown, ChevronRight, Trash2 } from 'lucide-react';
import StatusBadge from '../../StatusBadge.jsx';
import { formatTimestamp } from './opsFormatters.js';

export default function IncidentsTab({
  connectionStatus,
  isAdmin,
  canOperate,
  isLoadingInitial,
  sortedIncidents,
  resolvedCount,
  clearingResolved,
  clearResolved,
  submittedIncidents,
  aiConfiguration,
  incidentDetailsById,
  toggleIncidentTimeline,
  transitionIncident,
  approve,
  reject,
  sectionError,
}) {
  return (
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
            <strong>{sectionError ? 'Incidents could not be loaded' : 'No incidents recorded'}</strong>
            <span>{sectionError ? `${sectionError} Retry when Brain Service is available.` : 'Incidents will appear here when Brain Service detects a condition.'}</span>
          </div>
        )}
      </div>
    </section>
  );
}
