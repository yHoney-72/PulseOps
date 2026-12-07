const STATUS_ALIASES = {
  UP: 'HEALTHY',
  DOWN: 'UNHEALTHY',
  ACTIVE: 'UNKNOWN',
};

export function canonicalStatus(status) {
  const normalized = String(status || 'UNKNOWN').trim().toUpperCase();
  return STATUS_ALIASES[normalized] || normalized || 'UNKNOWN';
}

export function statusLabel(status) {
  return canonicalStatus(status)
    .toLowerCase()
    .replace(/(^|[._\s-])\w/g, (letter) => letter.toUpperCase())
    .replace(/[._-]/g, ' ');
}
