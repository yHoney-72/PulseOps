import { canonicalStatus } from './status.js';

export const SERVICE_HEALTH_STATES = [
  'HEALTHY',
  'UNHEALTHY',
  'UNREACHABLE',
  'STALE',
  'STOPPED',
  'UNKNOWN',
];

export function getServiceHealthCounts(services) {
  const counts = Object.fromEntries(SERVICE_HEALTH_STATES.map((state) => [state, 0]));
  for (const service of services) {
    const state = canonicalStatus(service.state);
    counts[state] = (counts[state] || 0) + 1;
  }
  return counts;
}

export function getInstanceAvailabilityCounts(instances) {
  const counts = Object.fromEntries(SERVICE_HEALTH_STATES.map((state) => [state, 0]));
  for (const instance of instances) {
    const state = canonicalStatus(instance.availability);
    counts[state] = (counts[state] || 0) + 1;
  }
  return counts;
}

export function serviceMatchesHealthFilter(service, filter) {
  return !filter || canonicalStatus(service.state) === filter;
}

export function formatBytes(value) {
  if (!Number.isFinite(value) || value < 0) return '—';
  if (value === 0) return '0 B';
  const units = ['B', 'KiB', 'MiB', 'GiB', 'TiB'];
  const index = Math.min(Math.floor(Math.log(value) / Math.log(1024)), units.length - 1);
  const formatted = (value / 1024 ** index).toFixed(index === 0 ? 0 : 1);
  return `${formatted} ${units[index]}`;
}

export function formatMetricValue(name, value) {
  if (!Number.isFinite(value) || value < 0) return '—';
  if (name.endsWith('.bytes')) return formatBytes(value);
  if (name === 'process.cpu.usage' || name === 'system.cpu.usage') {
    return `${(value * 100).toFixed(1)}%`;
  }
  if (name === 'process.uptime.seconds') {
    const totalSeconds = Math.floor(value);
    const days = Math.floor(totalSeconds / 86_400);
    const hours = Math.floor((totalSeconds % 86_400) / 3_600);
    const minutes = Math.floor((totalSeconds % 3_600) / 60);
    return days ? `${days}d ${hours}h ${minutes}m` : `${hours}h ${minutes}m`;
  }
  if (name === 'http.server.requests.duration.seconds') return `${value.toFixed(2)} s`;
  if (name.endsWith('.seconds')) return `${value.toLocaleString()} s`;
  if (name.endsWith('.ms')) return `${value.toLocaleString()} ms`;
  return value.toLocaleString(undefined, { maximumSignificantDigits: 5 });
}

const METRIC_LABELS = {
  'jvm.memory.heap.used.bytes': 'Heap used',
  'jvm.memory.heap.committed.bytes': 'Heap committed',
  'jvm.memory.heap.max.bytes': 'Heap max',
  'jvm.memory.nonheap.used.bytes': 'Non-heap used',
  'jvm.memory.nonheap.committed.bytes': 'Non-heap committed',
  'jvm.memory.nonheap.max.bytes': 'Non-heap max',
  'jvm.memory.runtime.max.bytes': 'Runtime max memory',
  'process.uptime.seconds': 'Process uptime',
  'jvm.runtime.available.processors': 'Available CPUs',
  'jvm.threads.live': 'Live threads',
  'jvm.threads.daemon': 'Daemon threads',
  'jvm.threads.peak': 'Peak threads',
  'jvm.gc.collections.count': 'GC collections',
  'jvm.gc.collection.time.ms': 'GC pause time',
  'process.cpu.usage': 'Process CPU',
  'system.cpu.usage': 'System CPU',
  'system.memory.total.bytes': 'Host memory total',
  'system.memory.free.bytes': 'Host memory free',
  'http.server.requests.count': 'Total HTTP requests',
  'http.server.requests.duration.seconds': 'Total request duration',
};

const METRIC_GROUPS = [
  {
    id: 'jvm-memory',
    title: 'JVM Memory',
    keys: [
      'jvm.memory.heap.used.bytes',
      'jvm.memory.heap.committed.bytes',
      'jvm.memory.heap.max.bytes',
      'jvm.memory.nonheap.used.bytes',
      'jvm.memory.nonheap.committed.bytes',
      'jvm.memory.nonheap.max.bytes',
      'jvm.memory.runtime.max.bytes',
    ],
  },
  {
    id: 'runtime',
    title: 'Runtime & Threads',
    keys: [
      'process.uptime.seconds',
      'jvm.threads.live',
      'jvm.threads.daemon',
      'jvm.threads.peak',
      'jvm.runtime.available.processors',
    ],
  },
  {
    id: 'gc',
    title: 'Garbage Collection',
    keys: [
      'jvm.gc.collections.count',
      'jvm.gc.collection.time.ms',
    ],
  },
  {
    id: 'system',
    title: 'CPU & Host Memory',
    keys: [
      'process.cpu.usage',
      'system.cpu.usage',
      'system.memory.total.bytes',
      'system.memory.free.bytes',
    ],
  },
  {
    id: 'http',
    title: 'HTTP Traffic',
    keys: [
      'http.server.requests.count',
      'http.server.requests.duration.seconds',
    ],
  },
];

function formatDynamicMetricLabel(key) {
  if (METRIC_LABELS[key]) return METRIC_LABELS[key];
  const statusMatch = /^http\.server\.requests\.status\.(\d{3})\.count$/.exec(key);
  if (statusMatch) return `HTTP ${statusMatch[1]} count`;
  return key
    .replace(/\.(bytes|seconds|ms|count)$/i, '')
    .split('.')
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' ');
}

export function groupObservabilityMetrics(metrics) {
  if (!metrics || typeof metrics !== 'object') return [];
  const remaining = new Map(
    Object.entries(metrics).filter(([, value]) => Number.isFinite(value) && value >= 0),
  );
  if (!remaining.size) return [];

  const groups = [];
  for (const group of METRIC_GROUPS) {
    const items = [];
    for (const key of group.keys) {
      if (remaining.has(key)) {
        const value = remaining.get(key);
        items.push({
          key,
          label: formatDynamicMetricLabel(key),
          rawValue: value,
          formattedValue: formatMetricValue(key, value),
        });
        remaining.delete(key);
      }
    }
    if (group.id === 'http') {
      const httpKeys = [...remaining.keys()]
        .filter((key) => key.startsWith('http.server.requests.'))
        .sort();
      for (const key of httpKeys) {
        const value = remaining.get(key);
        items.push({
          key,
          label: formatDynamicMetricLabel(key),
          rawValue: value,
          formattedValue: formatMetricValue(key, value),
        });
        remaining.delete(key);
      }
    }
    if (items.length) {
      groups.push({ id: group.id, title: group.title, items });
    }
  }

  if (remaining.size) {
    const otherItems = [...remaining.entries()]
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([key, value]) => ({
        key,
        label: formatDynamicMetricLabel(key),
        rawValue: value,
        formattedValue: formatMetricValue(key, value),
      }));
    groups.push({ id: 'other', title: 'Other Reported Metrics', items: otherItems });
  }
  return groups;
}

export function extractInstanceMetricBars(metrics) {
  if (!metrics || typeof metrics !== 'object') return [];
  const bars = [];
  const heapUsed = metrics['jvm.memory.heap.used.bytes'];
  const heapMax = metrics['jvm.memory.heap.max.bytes'];
  if (Number.isFinite(heapUsed) && heapUsed >= 0 && Number.isFinite(heapMax) && heapMax > 0) {
    const percent = Math.min(100, Math.round((heapUsed / heapMax) * 100));
    bars.push({
      id: 'heap',
      label: 'JVM heap usage',
      detail: `${formatBytes(heapUsed)} / ${formatBytes(heapMax)} (${percent}%)`,
      percent,
      tone: percent >= 85 ? 'danger' : percent >= 70 ? 'warning' : 'normal',
    });
  }
  const processCpu = metrics['process.cpu.usage'];
  if (Number.isFinite(processCpu) && processCpu >= 0) {
    const percent = Math.min(100, Math.round(processCpu * 100));
    bars.push({
      id: 'process-cpu',
      label: 'Process CPU load',
      detail: `${(processCpu * 100).toFixed(1)}%`,
      percent,
      tone: percent >= 85 ? 'danger' : percent >= 70 ? 'warning' : 'normal',
    });
  }
  const sysTotal = metrics['system.memory.total.bytes'];
  const sysFree = metrics['system.memory.free.bytes'];
  if (Number.isFinite(sysTotal) && sysTotal > 0 && Number.isFinite(sysFree) && sysFree >= 0) {
    const sysUsed = Math.max(0, sysTotal - sysFree);
    const percent = Math.min(100, Math.round((sysUsed / sysTotal) * 100));
    bars.push({
      id: 'host-memory',
      label: 'Host memory used',
      detail: `${formatBytes(sysUsed)} / ${formatBytes(sysTotal)} (${percent}%)`,
      percent,
      tone: percent >= 85 ? 'danger' : percent >= 70 ? 'warning' : 'normal',
    });
  }
  return bars;
}

export function resolveObservabilityStatus(instance, snapshotEntry) {
  if (snapshotEntry?.loading && !snapshotEntry?.data) {
    return {
      status: 'LOADING',
      badgeDomain: 'observability',
      badgeStatus: 'PENDING',
      message: 'Fetching latest observability snapshot…',
    };
  }
  if (snapshotEntry?.error) {
    return {
      status: 'ERROR',
      badgeDomain: 'observability',
      badgeStatus: 'ERROR',
      message: snapshotEntry.data
        ? `Snapshot refresh failed (${snapshotEntry.error}). Showing previously collected metrics.`
        : `Observability snapshot failed to load (${snapshotEntry.error}).`,
    };
  }
  const backendState = String(instance?.diagnostics?.observabilityState || '').toUpperCase();
  if (backendState === 'STALE') {
    return {
      status: 'STALE',
      badgeDomain: 'observability',
      badgeStatus: 'STALE',
      message: 'Observability snapshot is stale; the instance may have stopped publishing or its heartbeat is delayed.',
    };
  }
  if (snapshotEntry?.missing || backendState === 'MISSING') {
    return {
      status: 'MISSING',
      badgeDomain: 'observability',
      badgeStatus: 'MISSING',
      message: 'No observability snapshot has been published yet for this instance.',
    };
  }
  if (snapshotEntry?.data) {
    return {
      status: 'AVAILABLE',
      badgeDomain: 'observability',
      badgeStatus: 'AVAILABLE',
      message: '',
    };
  }
  return {
    status: 'UNKNOWN',
    badgeDomain: 'observability',
    badgeStatus: 'UNKNOWN',
    message: 'Instance observability status was not reported.',
  };
}

export function mergeServiceFleet(registryServices = [], controlPlaneServices = []) {
  const cpByName = new Map(
    (Array.isArray(controlPlaneServices) ? controlPlaneServices : [])
      .filter((item) => item?.serviceName)
      .map((item) => [item.serviceName, item]),
  );
  const regByName = new Map(
    (Array.isArray(registryServices) ? registryServices : [])
      .filter((item) => item?.serviceName)
      .map((item) => [item.serviceName, item]),
  );
  const serviceNames = [...new Set([...regByName.keys(), ...cpByName.keys()])];

  return serviceNames.map((serviceName) => {
    const reg = regByName.get(serviceName) || null;
    const cp = cpByName.get(serviceName) || null;
    const regInstances = Array.isArray(reg?.instances) ? reg.instances : [];
    const cpInstances = Array.isArray(cp?.instances) ? cp.instances : [];
    const regInstById = new Map(
      regInstances
        .filter((inst) => inst?.instanceId)
        .map((inst) => [inst.instanceId, inst]),
    );
    const cpInstById = new Map(
      cpInstances
        .filter((inst) => inst?.instanceId)
        .map((inst) => [inst.instanceId, inst]),
    );

    const instanceIds = cpInstances.length
      ? [...new Set([...cpInstById.keys(), ...regInstById.keys()])]
      : [...regInstById.keys()];

    const mergedInstances = instanceIds.map((instanceId) => {
      const cpInst = cpInstById.get(instanceId) || null;
      const regInst = regInstById.get(instanceId) || null;
      const availability = cpInst?.availability
        || (regInst?.status ? canonicalStatus(regInst.status) : 'UNKNOWN');
      const registrationState = cpInst?.registrationState
        || (regInst
          ? (String(regInst.status || '').toUpperCase() === 'STOPPED' ? 'DEREGISTERED' : 'REGISTERED')
          : null);
      return {
        instanceId,
        serviceName,
        host: cpInst?.host || regInst?.host || null,
        hostIp: cpInst?.hostIp || reg?.hostIp || null,
        port: cpInst?.port ?? regInst?.port ?? reg?.port ?? null,
        pid: cpInst?.pid ?? null,
        runtimeType: cpInst?.runtimeType || regInst?.runtimeType || reg?.runtimeType || null,
        javaVersion: cpInst?.javaVersion || reg?.javaVersion || null,
        javaVendor: cpInst?.javaVendor || reg?.javaVendor || null,
        containerName: regInst?.containerName || null,
        active: Boolean(regInst?.active || (reg?.activeInstanceId && reg.activeInstanceId === instanceId)),
        registrationState,
        availability,
        rawStatus: regInst?.status || cpInst?.availability || 'UNKNOWN',
        lastHeartbeatAt: cpInst?.lastHeartbeatAt || regInst?.lastHeartbeatAt || null,
        health: cpInst?.health || null,
        diagnostics: cpInst?.diagnostics || null,
      };
    });

    const effectiveStatus = cp?.state || reg?.status || 'UNKNOWN';
    const healthyInstances = cp?.healthyInstances ?? mergedInstances.filter(
      (inst) => canonicalStatus(inst.availability) === 'HEALTHY',
    ).length;

    return {
      ...(reg || {}),
      serviceName,
      status: effectiveStatus,
      state: cp?.state || canonicalStatus(effectiveStatus),
      hostIp: reg?.hostIp || mergedInstances[0]?.hostIp || null,
      port: reg?.port ?? mergedInstances[0]?.port ?? null,
      pid: reg?.pid ?? mergedInstances[0]?.pid ?? null,
      runtimeType: reg?.runtimeType || mergedInstances[0]?.runtimeType || null,
      autoHealEnabled: Boolean(reg?.autoHealEnabled),
      approvalRequired: Boolean(reg?.approvalRequired),
      latestHeartbeatAt: cp?.latestHeartbeatAt || reg?.lastHeartbeat || null,
      instanceCount: Math.max(cp?.instanceCount ?? 0, mergedInstances.length),
      healthyInstances,
      instances: mergedInstances,
      hasPolicyControl: Boolean(reg),
    };
  });
}
