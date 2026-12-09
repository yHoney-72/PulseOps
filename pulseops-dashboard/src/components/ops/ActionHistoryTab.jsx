import { ChevronDown, ChevronRight, History } from 'lucide-react';
import { formatTimestamp } from './opsFormatters.js';

export default function ActionHistoryTab({
  actionHistory,
  actionHistoryHasMore,
  actionHistoryLoading,
  actionHistoryError,
  actionHistoryExpanded,
  setActionHistoryExpanded,
  connectionStatus,
  loadActionHistory,
}) {
  return (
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
  );
}
