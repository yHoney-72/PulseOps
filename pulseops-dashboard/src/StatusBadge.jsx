import { canonicalStatus, statusLabel } from './status.js';

const HEALTH_DOMAINS = new Set(['health', 'availability']);

function normalizeDomainStatus(status, domain) {
  const rawStatus = String(status || 'UNKNOWN').trim().toUpperCase() || 'UNKNOWN';
  return HEALTH_DOMAINS.has(domain) ? canonicalStatus(rawStatus) : rawStatus;
}

function formatDomainLabel(status, domain) {
  if (HEALTH_DOMAINS.has(domain)) return statusLabel(status);
  return status
    .toLowerCase()
    .replace(/(^|[._\s-])\w/g, (letter) => letter.toUpperCase())
    .replace(/[._-]/g, ' ');
}

export default function StatusBadge({ status, domain = 'health' }) {
  const normalizedDomain = ['health', 'availability', 'registration', 'observability', 'incident', 'action']
    .includes(domain) ? domain : 'generic';
  const normalizedStatus = normalizeDomainStatus(status, normalizedDomain);
  const statusClass = normalizedStatus.toLowerCase().replace(/[^a-z0-9_-]/g, '-');

  return (
    <span
      className={`product-status product-status-${statusClass} product-status-domain-${normalizedDomain}`}
      data-status-domain={normalizedDomain}
    >
      {formatDomainLabel(normalizedStatus, normalizedDomain)}
    </span>
  );
}
