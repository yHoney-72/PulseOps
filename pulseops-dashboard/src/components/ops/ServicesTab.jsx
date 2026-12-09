import { createPortal } from 'react-dom';
import { AlertTriangle, ChevronRight, Server, Terminal } from 'lucide-react';
import StatusBadge from '../../StatusBadge.jsx';
import { InstanceDetailsPanel, Toggle } from './OpsShared.jsx';

export default function ServicesTab({
  services,
  selectedServiceName,
  setSelectedServiceName,
  connectionStatus,
  lastSync,
  isLoadingInitial,
  sectionError,
  updatingPolicies,
  policyErrors,
  canOperate,
  updatePolicy,
  expandedInstances,
  toggleInstanceExpanded,
  snapshotsByInstance,
  fetchSnapshotForInstance,
  openLogs,
  logs,
}) {
  return (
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
          <strong>{sectionError ? 'Services could not be loaded' : 'No services registered'}</strong>
          <span>{sectionError ? `${sectionError} Retry when Brain Service is available.` : 'Services appear here after registering with Brain Service via @EnablePulseOps.'}</span>
        </div>
      )}
    </section>
  );
}
