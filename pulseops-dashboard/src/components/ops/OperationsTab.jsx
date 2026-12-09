import { RotateCcw } from 'lucide-react';

export default function OperationsTab({
  services,
  chaosService,
  setChaosService,
  hasValidChaosTarget,
  canOperate,
  connectionStatus,
  triggerChaos,
  triggerHeal,
}) {
  return (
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
  );
}
