const API = '/api/v1';
let csrfToken = '';

export function setControlPlaneCsrfToken(token) {
  csrfToken = token || '';
}

export class ControlPlaneApiError extends Error {
  constructor(status, statusText, message) {
    const statusLabel = `${status}${statusText ? ` ${statusText}` : ''}`;
    super(message ? `${statusLabel} — ${message}` : statusLabel);
    this.name = 'ControlPlaneApiError';
    this.status = status;
  }
}

export function createControlPlaneClient({
  operatorApiKey = '',
  fetchImpl = (...args) => fetch(...args),
  timeoutMs = 8000,
} = {}) {
  async function request(path, {
    method = 'GET',
    body,
    optional = false,
    allowErrorStatuses = [],
    requestTimeoutMs = timeoutMs,
    responseType = 'json',
  } = {}) {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), requestTimeoutMs);
    const headers = { Accept: responseType === 'text' ? 'text/plain' : 'application/json' };
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (operatorApiKey) headers['X-PulseOps-Operator-Key'] = operatorApiKey;
    if (!['GET', 'HEAD', 'OPTIONS'].includes(method.toUpperCase()) && csrfToken) {
      headers['X-XSRF-TOKEN'] = csrfToken;
    }

    try {
      const response = await fetchImpl(`${API}${path}`, {
        method,
        headers,
        ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
        signal: controller.signal,
        credentials: 'same-origin',
      });

      if (optional && response.status === 404) return null;

      const text = await response.text();
      let payload = text || null;
      if (text && responseType === 'json') {
        try {
          payload = JSON.parse(text);
        } catch {
          if (response.ok || allowErrorStatuses.includes(response.status)) {
            throw new Error('Brain Service returned an invalid JSON response.');
          }
        }
      }

      if (response.status === 401) {
        window.dispatchEvent(new CustomEvent('pulseops:session-expired'));
      }
      if (!response.ok && !allowErrorStatuses.includes(response.status)) {
        const detail = payload?.message || payload?.error || payload?.detail
          || (typeof payload === 'string' ? payload : '');
        throw new ControlPlaneApiError(response.status, response.statusText, detail);
      }
      return payload;
    } finally {
      clearTimeout(timeout);
    }
  }

  const get = (path, options) => request(path, options);
  const post = (path, body, requestTimeoutMs = timeoutMs) =>
    request(path, { method: 'POST', body, requestTimeoutMs, allowErrorStatuses: [409, 502] });
  const postLifecycle = (path, requestTimeoutMs = timeoutMs) =>
    request(path, { method: 'POST', requestTimeoutMs });

  return {
    listServices: () => get('/control-plane/services'),
    getService: (serviceName) => get(`/control-plane/services/${encodeURIComponent(serviceName)}`),
    listInstances: (serviceName) =>
      get(`/control-plane/services/${encodeURIComponent(serviceName)}/instances`),
    getInstance: (instanceId) =>
      get(`/control-plane/instances/${encodeURIComponent(instanceId)}`),
    getSnapshot: (instanceId) =>
      get(`/observability/snapshots/${encodeURIComponent(instanceId)}`, { optional: true }),
    getAiConfiguration: () => get('/ai/configuration'),
    updateAiConfiguration: (configuration) =>
      request('/ai/configuration', { method: 'PUT', body: configuration }),
    verifyAiConfiguration: (requestTimeoutMs) =>
      post('/ai/configuration/verify', undefined, requestTimeoutMs),
    listMetricHistory: ({ serviceName, instanceId, page = 0, limit = 100 } = {}) => {
      const query = new URLSearchParams({ page: String(page), limit: String(limit) });
      if (serviceName) query.set('serviceName', serviceName);
      if (instanceId) query.set('instanceId', instanceId);
      return get(`/observability/history?${query}`);
    },
    listActionHistory: ({ target, page = 0, limit = 100 } = {}) => {
      const query = new URLSearchParams({ page: String(page), limit: String(limit) });
      if (target) query.set('target', target);
      return get(`/action-history?${query}`);
    },
    listIncidents: ({ status, serviceName, instanceId } = {}) => {
      const query = new URLSearchParams();
      if (status) query.set('status', status);
      if (serviceName) query.set('serviceName', serviceName);
      if (instanceId) query.set('instanceId', instanceId);
      return get(`/incident-lifecycle/incidents${query.size ? `?${query}` : ''}`);
    },
    getIncident: (incidentId) =>
      get(`/incident-lifecycle/incidents/${encodeURIComponent(incidentId)}`),
    acknowledgeIncident: (incidentId) =>
      postLifecycle(`/incident-lifecycle/incidents/${encodeURIComponent(incidentId)}/acknowledge`),
    resolveIncident: (incidentId) =>
      postLifecycle(`/incident-lifecycle/incidents/${encodeURIComponent(incidentId)}/resolve`),
    diagnoseIncident: (incidentId) =>
      postLifecycle(`/incident-lifecycle/incidents/${encodeURIComponent(incidentId)}/diagnose`, 30000),
    listRegistryServices: () => get('/registry/services'),
    listOperationsIncidents: () => get('/incidents'),
    getSystemStatus: () => get('/system/status'),
    getServiceLogs: (serviceName) =>
      get(`/registry/services/${encodeURIComponent(serviceName)}/logs`, { responseType: 'text' }),
    updateServicePolicy: (serviceName, policy) =>
      request(`/registry/services/${encodeURIComponent(serviceName)}/policy`, {
        method: 'PATCH',
        body: policy,
      }),
    runChaos: (serviceName, action) =>
      request(`/chaos/${encodeURIComponent(serviceName)}`, { method: 'POST', body: action }),
    getChaosStatus: (serviceName) =>
      get(`/chaos/${encodeURIComponent(serviceName)}`),
    runHealing: (serviceName, action) =>
      request(`/chaos/${encodeURIComponent(serviceName)}/heal`, { method: 'POST', body: action }),
    approveOperationsIncident: (incidentId) =>
      postLifecycle(`/incidents/${encodeURIComponent(incidentId)}/approve`),
    rejectOperationsIncident: (incidentId) =>
      postLifecycle(`/incidents/${encodeURIComponent(incidentId)}/reject`),
    clearResolvedOperationsIncidents: () =>
      request('/incidents/resolved', { method: 'DELETE' }),
    startDemoSession: () => postLifecycle('/auth/session/demo'),
    logout: async () => {
      await request('/auth/session', { method: 'DELETE', allowErrorStatuses: [401] });
      setControlPlaneCsrfToken('');
    },
  };
}
