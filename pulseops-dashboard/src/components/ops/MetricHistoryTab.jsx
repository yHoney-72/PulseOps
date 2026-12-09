import { ChevronDown, ChevronRight, History } from 'lucide-react';
import { formatTimestamp } from './opsFormatters.js';

export default function MetricHistoryTab({
  services,
  metricHistory,
  metricHistoryService,
  setMetricHistoryService,
  metricHistoryExpanded,
  setMetricHistoryExpanded,
  metricHistoryHasMore,
  metricHistoryLoading,
  metricHistoryError,
  connectionStatus,
  loadMetricHistory,
}) {
  return (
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
  );
}
