import {
  Activity, AlertTriangle, Bot, History, Server, Settings2,
} from 'lucide-react';

export const NAVIGATION_ITEMS = [
  { id: 'ops-overview', label: 'Overview', icon: Activity },
  { id: 'ops-services', label: 'Services', icon: Server },
  { id: 'ops-metric-history', label: 'Metric history', icon: History },
  { id: 'ops-incidents', label: 'Incidents', icon: AlertTriangle },
  { id: 'ops-action-history', label: 'Action history', icon: History },
  { id: 'ops-ai-configuration', label: 'AI Configuration', icon: Bot },
  { id: 'ops-operations', label: 'Operations', icon: Settings2 },
];

export function formatTimestamp(value) {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString();
}

export function isResolvedIncident(incident) {
  return String(incident?.status || '').trim().toUpperCase() === 'RESOLVED';
}

export function formatVerifiedChaosResult(action, status) {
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

export function formatVerifiedHealingResult(action, value, result) {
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
