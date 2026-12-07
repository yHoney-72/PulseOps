import { describe, expect, it } from 'vitest';
import {
  formatBytes, formatMetricValue, getInstanceAvailabilityCounts,
  getServiceHealthCounts, groupObservabilityMetrics, mergeServiceFleet,
  resolveObservabilityStatus, serviceMatchesHealthFilter,
} from './servicePresentation.js';

describe('service and observability presentation', () => {
  it('counts aggregate service health without conflating it with instance availability', () => {
    const services = [
      { state: 'UP' },
      { state: 'UNHEALTHY' },
      { state: 'UNKNOWN' },
    ];
    const instances = [
      { availability: 'HEALTHY' },
      { availability: 'STALE' },
      { availability: 'ACTIVE' },
    ];

    expect(getServiceHealthCounts(services)).toMatchObject({
      HEALTHY: 1,
      UNHEALTHY: 1,
      UNKNOWN: 1,
    });
    expect(getInstanceAvailabilityCounts(instances)).toMatchObject({
      HEALTHY: 1,
      STALE: 1,
      UNKNOWN: 1,
    });
    expect(serviceMatchesHealthFilter(services[0], 'HEALTHY')).toBe(true);
    expect(serviceMatchesHealthFilter(services[1], 'HEALTHY')).toBe(false);
  });

  it('formats byte and runtime metrics with readable units', () => {
    expect(formatBytes(0)).toBe('0 B');
    expect(formatBytes(1_048_576)).toBe('1.0 MiB');
    expect(formatBytes(Number.NaN)).toBe('—');
    expect(formatMetricValue('process.cpu.usage', 0.125)).toBe('12.5%');
    expect(formatMetricValue('process.uptime.seconds', 90_061)).toBe('1d 1h 1m');
    expect(formatMetricValue('http.server.requests.duration.seconds', 1.25)).toBe('1.25 s');
    expect(formatMetricValue('jvm.threads.live', 8)).toBe('8');
    expect(formatMetricValue('jvm.threads.live', Number.NaN)).toBe('—');
  });

  it('merges registry and control-plane instances without dropping a service replica', () => {
    const registry = [{
      serviceName: 'payments',
      status: 'UP',
      autoHealEnabled: true,
      approvalRequired: false,
      instances: [{
        instanceId: 'payments-1',
        host: 'node-a',
        port: 8080,
        status: 'UP',
        active: true,
      }],
    }];
    const controlPlane = [{
      serviceName: 'payments',
      state: 'HEALTHY',
      instanceCount: 2,
      healthyInstances: 1,
      instances: [
        {
          instanceId: 'payments-1',
          availability: 'HEALTHY',
          registrationState: 'REGISTERED',
          health: { state: 'UP', checkedAt: '2026-01-15T10:00:00Z' },
        },
        {
          instanceId: 'payments-2',
          availability: 'STALE',
          registrationState: 'REGISTERED',
          lastHeartbeatAt: '2026-01-15T09:55:00Z',
          diagnostics: { observabilityState: 'STALE' },
        },
      ],
    }];

    const [service] = mergeServiceFleet(registry, controlPlane);
    expect(service.instances.map((item) => item.instanceId)).toEqual(['payments-1', 'payments-2']);
    expect(service.instances[0]).toMatchObject({
      host: 'node-a',
      port: 8080,
      availability: 'HEALTHY',
      registrationState: 'REGISTERED',
    });
    expect(service.instances[1]).toMatchObject({
      availability: 'STALE',
      lastHeartbeatAt: '2026-01-15T09:55:00Z',
      diagnostics: { observabilityState: 'STALE' },
    });
    expect(service).toMatchObject({
      autoHealEnabled: true,
      approvalRequired: false,
      healthyInstances: 1,
      hasPolicyControl: true,
    });
    expect(resolveObservabilityStatus(service.instances[1], { data: { metrics: {} } }).status).toBe('STALE');
  });

  it('prefers control-plane aggregate availability over stale or heartbeat UP registry status', () => {
    const registry = [{
      serviceName: 'consumer',
      status: 'UP',
      instances: [{ instanceId: 'consumer-1', status: 'UP', active: true }],
    }];
    const controlPlane = [{
      serviceName: 'consumer',
      state: 'UNHEALTHY',
      instanceCount: 1,
      healthyInstances: 0,
      instances: [{ instanceId: 'consumer-1', availability: 'UNHEALTHY', registrationState: 'REGISTERED' }],
    }];

    const [service] = mergeServiceFleet(registry, controlPlane);
    expect(service.status).toBe('UNHEALTHY');
    expect(service.state).toBe('UNHEALTHY');
    expect(service.healthyInstances).toBe(0);
  });

  it('groups known and service-reported metrics without inventing fields', () => {
    const groups = groupObservabilityMetrics({
      'jvm.memory.heap.used.bytes': 1024,
      'jvm.threads.live': 4,
      'http.server.requests.status.503.count': 2,
    });

    expect(groups.map((group) => group.title)).toEqual(['JVM Memory', 'Runtime & Threads', 'HTTP Traffic']);
    expect(groups.flatMap((group) => group.items.map((item) => item.key))).toEqual([
      'jvm.memory.heap.used.bytes',
      'jvm.threads.live',
      'http.server.requests.status.503.count',
    ]);
  });
});
