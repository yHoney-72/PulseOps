import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import App from './App.jsx';
import ProductDashboard from './ProductDashboard.jsx';
import StatusBadge from './StatusBadge.jsx';
import { canonicalStatus } from './status.js';

const operationsService = {
  serviceName: 'legacy-orders',
  status: 'UP',
  hostIp: '10.0.0.9',
  port: 8091,
  pid: 2146,
  runtimeType: 'LOCAL_JVM',
  heapUsedMb: 32,
  heapMaxMb: 128,
  autoHealEnabled: true,
  approvalRequired: false,
  instances: [{
    instanceId: 'legacy-orders-instance',
    host: 'orders-host',
    port: 8091,
    status: 'UP',
    active: true,
  }],
};

const awaitingApprovalIncident = {
  incidentId: 'INC-APPROVAL-1',
  serviceName: 'legacy-orders',
  severity: 'HIGH',
  status: 'AWAITING_APPROVAL',
  awaitingApproval: true,
  pendingAction: 'FLUSH_CACHE',
  triggeredAt: '2026-01-15T10:00:00Z',
  diagnosis: {
    rootCause: 'Heap pressure triggered cache buildup.',
    confidence: 0.91,
  },
};

function jsonResponse(body, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    statusText: status === 401 ? 'Unauthorized' : status === 503 ? 'Service Unavailable' : status === 502 ? 'Bad Gateway' : status === 409 ? 'Conflict' : 'Not Found',
    json: async () => body,
    text: async () => JSON.stringify(body),
  };
}

function configureSuccessfulFetch({
  authenticated = true,
  oidcEnabled = true,
  demoEnabled = false,
  role = 'ADMIN',
  services = [operationsService],
  incidents = [],
  controlPlaneServices = [],
  snapshots = {},
  metricHistory = [],
  actionHistory = [],
  systemStatus = { aiEnabled: false, remediationDryRun: true, healthPollingEnabled: true },
  aiConfiguration = {
    enabled: false,
    provider: 'google-gemini',
    model: 'gemini-2.5-flash',
    apiKeyConfigured: false,
    customEndpointConfigured: false,
    temperature: 0.2,
    connectTimeoutMs: 3000,
    responseTimeoutMs: 10000,
  },
} = {}) {
  let currentAuthenticated = authenticated;
  let currentServices = structuredClone(services);
  let currentIncidents = structuredClone(incidents);
  const chaosByService = new Map();
  const fetchMock = vi.fn(async (url, options = {}) => {
    const target = String(url);
    if (target.endsWith('/api/v1/auth/session/demo') && options.method === 'POST') {
      if (!demoEnabled) return jsonResponse({ authenticated: false, oidcEnabled, demoEnabled: false }, 404);
      currentAuthenticated = true;
      return jsonResponse({ authenticated: true, oidcEnabled, demoEnabled: true, user: 'portfolio-demo', roles: ['OPERATOR'], csrfToken: 'demo-csrf-token' });
    }
    if (target.endsWith('/api/v1/auth/session')) {
      if (options.method === 'DELETE') {
        currentAuthenticated = false;
        return jsonResponse({}, 204);
      }
      return currentAuthenticated
        ? jsonResponse({ authenticated: true, oidcEnabled, demoEnabled, user: 'operator@example.test', roles: [role], csrfToken: 'test-csrf-token' })
        : jsonResponse({ authenticated: false, oidcEnabled, demoEnabled, csrfToken: 'test-csrf-token' }, 401);
    }
    if (target.endsWith('/registry/services')) return jsonResponse(currentServices);
    if (target.includes('/registry/services/') && target.endsWith('/policy')) {
      const serviceName = decodeURIComponent(target.split('/registry/services/')[1].split('/')[0]);
      const service = currentServices.find((item) => item.serviceName === serviceName);
      if (!service) return jsonResponse({}, 404);
      Object.assign(service, JSON.parse(options.body || '{}'));
      return jsonResponse(service);
    }
    if (target.includes('/registry/services/') && target.endsWith('/logs')) {
      const serviceName = decodeURIComponent(target.split('/registry/services/')[1].split('/')[0]);
      return {
        ok: true,
        status: 200,
        statusText: 'OK',
        text: async () => `2026-01-15 INFO ${serviceName} healthy`,
      };
    }
    if (target.endsWith('/incidents')) return jsonResponse(currentIncidents);
    if (target.includes('/incident-lifecycle/incidents/')) {
      return jsonResponse({
        incident: { incidentId: 'INC-TIMELINE-1', status: 'OPEN' },
        history: [{
          eventType: 'DETECTED',
          actorType: 'SYSTEM',
          description: 'Persisted initial health failure.',
          occurredAt: '2026-01-15T10:00:00Z',
        }],
      });
    }
    if (target.includes('/incidents/') && (target.endsWith('/approve') || target.endsWith('/reject'))) {
      return jsonResponse({ success: true });
    }
    if (target.endsWith('/incidents/resolved') && options.method === 'DELETE') {
      currentIncidents = currentIncidents.filter((incident) => (
        String(incident.status || '').toUpperCase() !== 'RESOLVED'
      ));
      return jsonResponse(null, 204);
    }
    if (target.endsWith('/control-plane/services')) return jsonResponse(controlPlaneServices);
    if (target.endsWith('/ai/configuration/verify')) {
      if (!aiConfiguration.enabled) {
        return jsonResponse({
          success: false,
          errorCode: 'DISABLED',
          message: 'AI is disabled in Brain Service configuration.',
        }, 409);
      }
      return jsonResponse({
        success: true,
        provider: aiConfiguration.provider,
        model: aiConfiguration.model,
        checkedAt: '2026-01-15T10:00:00Z',
        message: 'Provider verification succeeded.',
      });
    }
    if (target.endsWith('/ai/configuration') && options.method === 'PUT') {
      Object.assign(aiConfiguration, JSON.parse(options.body || '{}'));
      return jsonResponse(aiConfiguration);
    }
    if (target.endsWith('/ai/configuration')) return jsonResponse(aiConfiguration);
    if (target.includes('/observability/history')) return jsonResponse(metricHistory);
    if (target.includes('/action-history')) return jsonResponse(actionHistory);
    if (target.includes('/observability/snapshots/')) {
      const instanceId = decodeURIComponent(target.split('/observability/snapshots/')[1]);
      return Object.hasOwn(snapshots, instanceId) ? jsonResponse(snapshots[instanceId]) : jsonResponse({}, 404);
    }
    if (target.endsWith('/system/status')) return jsonResponse(systemStatus);
    if (target.includes('/chaos/')) {
      const path = target.split('/api/v1')[1];
      const serviceName = decodeURIComponent(path.split('/')[2]);
      if (path.endsWith('/heal')) {
        const action = JSON.parse(options.body || '{}');
        return jsonResponse({
          action: action.action,
          ...(action.action === 'FLUSH_CACHE'
            ? { heapBeforeMb: 80, heapAfterMb: 65 }
            : { maxConcurrentRequests: action.action === 'THROTTLE' ? action.value : 1000 }),
        });
      }
      if (options.method === 'POST') {
        const action = JSON.parse(options.body || '{}');
        const status = chaosByService.get(serviceName) || {
          latencyMs: 0,
          errorRate: 0,
          memoryBallastMb: 0,
        };
        const nextStatus = { ...status };
        if (action.type === 'RESET') {
          Object.assign(nextStatus, { latencyMs: 0, errorRate: 0, memoryBallastMb: 0 });
        } else if (action.type === 'LATENCY') {
          nextStatus.latencyMs = action.value;
        } else if (action.type === 'ERROR') {
          nextStatus.errorRate = action.value;
        } else if (action.type === 'MEMORY') {
          nextStatus.memoryBallastMb = Math.min(256, nextStatus.memoryBallastMb + action.value);
        }
        chaosByService.set(serviceName, nextStatus);
        return jsonResponse(nextStatus);
      }
      return jsonResponse(chaosByService.get(serviceName) || {
        latencyMs: 0,
        errorRate: 0,
        memoryBallastMb: 0,
      });
    }
    return jsonResponse({}, 404);
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

async function connect(user, { mockSuccessfulLogin = true } = {}) {
  void user;
  void mockSuccessfulLogin;
  await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
}

describe('PulseOps dashboard + login', () => {
  beforeEach(() => {
    window.history.replaceState({}, '', '/');
    window.location.hash = '';
    vi.stubGlobal('scrollTo', vi.fn());
    localStorage.removeItem('pulseops_first_run_help_dismissed');
  });

  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it('keeps status meaning scoped to its domain', () => {
    const { container } = render(
      <>
        <StatusBadge status="UP" domain="health" />
        <StatusBadge status="ACTIVE" domain="registration" />
        <StatusBadge status="ACTIVE" domain="availability" />
        <StatusBadge status="OPEN" domain="incident" />
      </>,
    );

    expect(screen.getByText('Healthy')).toHaveAttribute('data-status-domain', 'health');
    expect(screen.getByText('Active')).toHaveAttribute('data-status-domain', 'registration');
    expect(screen.getByText('Unknown')).toHaveAttribute('data-status-domain', 'availability');
    expect(screen.getByText('Open')).toHaveAttribute('data-status-domain', 'incident');
    expect(container.querySelectorAll('.product-status')).toHaveLength(4);
  });

  it('uses the same canonical health status vocabulary for legacy and control-plane values', () => {
    expect(canonicalStatus('UP')).toBe('HEALTHY');
    expect(canonicalStatus('DOWN')).toBe('UNHEALTHY');
    expect(canonicalStatus('ACTIVE')).toBe('UNKNOWN');
  });

  it('protects routes behind the login screen when unauthenticated', async () => {
    window.location.hash = '#/services/legacy-orders';
    const fetchMock = configureSuccessfulFetch({ authenticated: false });
    render(<App />);

    expect(await screen.findByRole('link', { name: /sign in with identity provider/i })).toBeInTheDocument();
    expect(document.querySelector('.ops-workspace')).not.toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/registry/services'))).toBe(false);
  });

  it('does not offer shared-key dashboard login when OIDC is not configured', async () => {
    configureSuccessfulFetch({ authenticated: false, oidcEnabled: false });
    render(<ProductDashboard />);

    expect(await screen.findByText(/OIDC sign-in is unavailable/i)).toBeInTheDocument();
    expect(screen.queryByLabelText(/operator api key/i)).not.toBeInTheDocument();
  });

  it('launches a portfolio demo session when opt-in demo mode is enabled', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: false, oidcEnabled: false, demoEnabled: true });
    const user = userEvent.setup();
    render(<ProductDashboard />);

    const demoButton = await screen.findByRole('button', { name: /launch portfolio demo/i });
    await user.click(demoButton);

    await connect(user);
    expect(fetchMock.mock.calls.some(([url, opts]) => String(url).endsWith('/api/v1/auth/session/demo') && opts?.method === 'POST')).toBe(true);
    expect(screen.getByText(/portfolio-demo/i)).toBeInTheDocument();
  });

  it('redirects to live Operations and renders the real dashboard navigation', async () => {
    const fetchMock = configureSuccessfulFetch();
    const user = userEvent.setup();
    render(<App />);

    await connect(user);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    expect(window.location.hash).toBe('#/operations');
    expect(await screen.findByRole('heading', { name: 'Service operations' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Chaos testing' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Manual recovery' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Incident response' })).toBeInTheDocument();

    expect(screen.getByRole('navigation', { name: 'Main navigation' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^overview$/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^services$/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^incidents/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /ai configuration/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^operations$/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /fleet telemetry demo/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /guide|setup & controls/i })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Target service')).toHaveValue('');
    expect(screen.getByRole('button', { name: /inject latency/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /flush cache & gc/i })).toBeDisabled();

    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/control-plane/services'))).toBe(true);
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/registry/services'))).toBe(true);
    expect(localStorage.getItem('pulseops_operator_key')).toBeNull();
    expect(sessionStorage.getItem('pulseops_operator_key')).toBeNull();
  });

  it('normalizes legacy and removed routes into Operations when authenticated', async () => {
    window.history.replaceState({}, '', '/?view=operations');
    configureSuccessfulFetch({ authenticated: true });
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    expect(window.location.search).toBe('');
    expect(window.location.hash).toBe('#/operations');

    window.location.hash = '#/incidents';
    window.dispatchEvent(new HashChangeEvent('hashchange'));
    await waitFor(() => expect(window.location.hash).toBe('#/operations'));
    expect(document.querySelector('.ops-workspace')).toBeInTheDocument();
  });

  it('restores a valid browser session directly into Operations without asking for the key', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true, services: [] });
    render(<ProductDashboard />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    expect(await screen.findByText('No services registered')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([, options]) =>
      options?.headers?.['X-PulseOps-Operator-Key'])).toBe(false);
  });

  it('shows historical metric snapshots from Brain Service', async () => {
    configureSuccessfulFetch({
      metricHistory: [{
        serviceName: 'legacy-orders',
        instanceId: 'legacy-orders-instance',
        collectedAt: '2026-01-15T10:00:00Z',
        metrics: { 'jvm.memory.heap.used.bytes': 12345 },
      }],
    });
    const user = userEvent.setup();
    render(<App />);
    await connect(user);
    await user.click(await screen.findByRole('button', { name: /load history/i }));
    expect(await screen.findByText(/jvm.memory.heap.used.bytes: 12345/)).toBeInTheDocument();
    const metricHistorySection = document.getElementById('ops-metric-history');
    await user.click(within(metricHistorySection).getByRole('button', { name: /minimize/i }));
    expect(screen.queryByText(/jvm.memory.heap.used.bytes: 12345/)).not.toBeVisible();
    await user.click(within(metricHistorySection).getByRole('button', { name: /expand/i }));
    expect(screen.getByText(/jvm.memory.heap.used.bytes: 12345/)).toBeVisible();
  });

  it('allows administrators to edit non-secret AI settings in Brain Service', async () => {
    const fetchMock = configureSuccessfulFetch();
    const user = userEvent.setup();
    render(<App />);
    await connect(user);
    const temperature = await screen.findByLabelText('Temperature');
    await user.clear(temperature);
    await user.type(temperature, '0.55');
    await user.click(screen.getByRole('button', { name: /save ai settings/i }));
    await waitFor(() => {
      const update = fetchMock.mock.calls.find(([, options]) => options?.method === 'PUT');
      expect(update).toBeDefined();
      expect(JSON.parse(update[1].body).temperature).toBe(0.55);
      expect(JSON.parse(update[1].body)).not.toHaveProperty('apiKey');
    });
    expect(await screen.findByText(/AI settings saved and applied/i)).toBeInTheDocument();
  });

  it('keeps Viewer access read-only', async () => {
    configureSuccessfulFetch({ role: 'VIEWER', incidents: [awaitingApprovalIncident] });
    const user = userEvent.setup();
    render(<App />);
    await connect(user);
    await screen.findByRole('heading', { name: 'Chaos testing' });
    expect(screen.queryByRole('button', { name: /clear resolved/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /save ai settings/i })).not.toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /approve & execute/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /inject latency/i })).toBeDisabled();
  });

  it('preserves live Operations chaos, healing, logs, and incident approval workflows', async () => {
    const fetchMock = configureSuccessfulFetch({ incidents: [awaitingApprovalIncident] });
    const user = userEvent.setup();
    render(<App />);
    await connect(user);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    expect((await screen.findAllByText('legacy-orders')).length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText('Healthy').length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText('ACTIVE')).not.toBeInTheDocument();

    expect(screen.getByLabelText('Target service')).toHaveValue('');
    expect(screen.getByRole('button', { name: /inject latency/i })).toBeDisabled();
    await user.selectOptions(screen.getByLabelText('Target service'), 'legacy-orders');
    expect(screen.getByRole('button', { name: /inject latency/i })).toBeEnabled();

    await user.click(await screen.findByRole('button', { name: 'Open details for legacy-orders' }));
    await user.click(screen.getByRole('button', { name: /view logs/i }));
    expect(await screen.findByText(/2026-01-15 INFO legacy-orders healthy/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /inject latency/i }));
    expect(await screen.findByRole('alertdialog')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/chaos/legacy-orders'))).toBe(false);
    await user.click(screen.getByRole('button', { name: /run fault/i }));
    expect(await screen.findByText(/legacy-orders: Backend verified LATENCY: 4000 ms latency/i)).toBeInTheDocument();
    const chaosRequest = fetchMock.mock.calls.find(([url]) => String(url).endsWith('/chaos/legacy-orders'));
    expect(chaosRequest[1].method).toBe('POST');
    expect(chaosRequest[1].credentials).toBe('same-origin');
    expect(fetchMock.mock.calls.some(([url, options]) => (
      String(url).endsWith('/chaos/legacy-orders') && options?.method !== 'POST'
    ))).toBe(true);

    await user.click(screen.getByRole('button', { name: /flush cache & gc/i }));
    await user.click(await screen.findByRole('button', { name: /run recovery action/i }));
    expect(await screen.findByText(/legacy-orders: Backend FLUSH_CACHE result: heap 80 MB before, 65 MB after/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /approve & execute/i }));
    expect(await screen.findByRole('alertdialog')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /approve and execute/i }));
    await waitFor(() => expect(
      fetchMock.mock.calls.some(([url]) => String(url).endsWith('/incidents/INC-APPROVAL-1/approve')),
    ).toBe(true));
  });

  it('opens Payment Service details in an overlay with instances, metrics, and logs', async () => {
    const paymentService = {
      ...operationsService,
      serviceName: 'Payment Service',
      instances: [
        { instanceId: 'payment-instance-a', host: 'payments-a', port: 8092, status: 'UP', active: true },
        { instanceId: 'payment-instance-b', host: 'payments-b', port: 8092, status: 'UP', active: false },
      ],
    };
    configureSuccessfulFetch({
      services: [paymentService],
      snapshots: {
        'payment-instance-a': {
          collectedAt: '2026-01-15T10:00:00Z',
          metrics: { 'jvm.memory.heap.used.bytes': 1024, 'jvm.memory.heap.max.bytes': 4096 },
        },
      },
    });
    const user = userEvent.setup();
    render(<App />);
    await connect(user);

    const expand = await screen.findByRole('button', { name: 'Open details for Payment Service' });
    await user.click(expand);
    expect(await screen.findByRole('dialog', { name: 'Payment Service' })).toBeInTheDocument();
    expect(screen.getByText('Instances (2)')).toBeInTheDocument();
    expect(await screen.findByText('payment-instance-a')).toBeInTheDocument();
    expect(screen.getByText('payment-instance-b')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /details for instance payment-instance-a/i }));
    expect(await screen.findByText('JVM Memory')).toBeInTheDocument();
    expect(screen.getByText('1.0 KiB')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /view logs/i }));
    expect(await screen.findByText(/2026-01-15 INFO Payment Service healthy/i)).toBeInTheDocument();
    expect(document.querySelector('.ops-service-logs')).toBeInTheDocument();
  });

  it('refreshes Operations services, instances, snapshots, incidents, and system status on demand', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await screen.findByRole('heading', { name: 'Service operations' });
    const startIndex = fetchMock.mock.calls.length;

    await user.click(screen.getByRole('button', { name: /refresh operations data/i }));
    expect(await screen.findByText('Operations data refreshed')).toBeInTheDocument();

    const refreshedUrls = fetchMock.mock.calls.slice(startIndex).map(([url]) => String(url));
    expect(refreshedUrls.some((url) => url.endsWith('/registry/services'))).toBe(true);
    expect(refreshedUrls.some((url) => url.endsWith('/control-plane/services'))).toBe(true);
    expect(refreshedUrls.some((url) => url.endsWith('/incidents'))).toBe(true);
    expect(refreshedUrls.some((url) => url.endsWith('/system/status'))).toBe(true);
    expect(refreshedUrls.some((url) => url.endsWith('/ai/configuration'))).toBe(true);
    expect(refreshedUrls.some((url) => url.includes('/observability/snapshots/legacy-orders-instance'))).toBe(true);
  });

  it('does not report chaos success when the backend status does not match the requested action', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const successfulFetch = fetchMock.getMockImplementation();
    fetchMock.mockImplementation((url, options = {}) => (
      String(url).endsWith('/chaos/legacy-orders') && options.method !== 'POST'
        ? Promise.resolve(jsonResponse({ latencyMs: 0, errorRate: 0, memoryBallastMb: 0 }))
        : successfulFetch(url, options)
    ));
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    const targetService = await screen.findByLabelText('Target service');
    await waitFor(() => expect(targetService).toBeEnabled());
    await user.selectOptions(targetService, 'legacy-orders');
    await user.click(screen.getByRole('button', { name: /inject latency/i }));
    await user.click(await screen.findByRole('button', { name: /run fault/i }));

    expect((await screen.findAllByText(
      'Brain Service status did not confirm the requested LATENCY action.',
    )).length).toBeGreaterThan(0);
    expect(screen.queryByText(/Backend verified LATENCY/i)).not.toBeInTheDocument();
  });

  it('renders only the backend AI settings and verifies the configured provider through the session client', async () => {
    const fetchMock = configureSuccessfulFetch({
      authenticated: true,
      aiConfiguration: {
        enabled: true,
        provider: 'openai-compatible',
        model: 'ops-model',
        apiKeyConfigured: true,
        customEndpointConfigured: true,
        temperature: 0.25,
        connectTimeoutMs: 2500,
        responseTimeoutMs: 45000,
      },
    });
    const user = userEvent.setup();
    render(<App />);

    await screen.findByText('openai-compatible');
    expect(screen.getByText('ops-model')).toBeInTheDocument();
    expect(screen.getAllByText('Configured')).toHaveLength(2);
    expect(screen.getByText('0.25')).toBeInTheDocument();
    expect(screen.queryByLabelText(/prompt/i)).not.toBeInTheDocument();
    const setTimeoutSpy = vi.spyOn(window, 'setTimeout');
    await user.click(screen.getByRole('button', { name: /verify provider connection/i }));

    expect(await screen.findByText('Provider verified')).toBeInTheDocument();
    expect(setTimeoutSpy).toHaveBeenCalledWith(expect.any(Function), 52_500);
    setTimeoutSpy.mockRestore();
    const verifyRequest = fetchMock.mock.calls.find(([url]) => String(url).endsWith('/ai/configuration/verify'));
    expect(verifyRequest[1].method).toBe('POST');
    expect(verifyRequest[1].credentials).toBe('same-origin');
    expect(verifyRequest[1].headers['X-PulseOps-Operator-Key']).toBeUndefined();
  });

  it('lets the operator verify and see why a disabled AI provider cannot connect', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const user = userEvent.setup();
    render(<App />);

    await screen.findByText('google-gemini');
    const verifyButton = screen.getByRole('button', { name: /verify provider connection/i });
    expect(verifyButton).toBeEnabled();
    expect(screen.getByText(/AI diagnosis is disabled; verification will report/i)).toBeInTheDocument();

    await user.click(verifyButton);
    expect(await screen.findByText('Provider verification failed')).toBeInTheDocument();
    expect(screen.getAllByText('AI is disabled in Brain Service configuration.').length).toBeGreaterThan(0);
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/ai/configuration/verify'))).toBe(true);
  });

  it('shows section-specific errors when incidents and AI configuration fail to load', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const originalFetch = fetchMock.getMockImplementation();
    fetchMock.mockImplementation((url, options = {}) => {
      const target = String(url);
      if (target.endsWith('/ai/configuration') || target.endsWith('/incidents')) {
        return Promise.resolve(jsonResponse({ message: 'Backend unavailable' }, 503));
      }
      return originalFetch(url, options);
    });
    render(<App />);

    expect(await screen.findByText('AI configuration could not be loaded')).toBeInTheDocument();
    expect(await screen.findByText('Incidents could not be loaded')).toBeInTheDocument();
  });

  it('loads incident timeline events from the lifecycle detail endpoint', async () => {
    const fetchMock = configureSuccessfulFetch({
      authenticated: true,
      incidents: [{
        incidentId: 'INC-TIMELINE-1',
        serviceName: 'legacy-orders',
        severity: 'HIGH',
        status: 'OPEN',
        triggeredAt: '2026-01-15T10:00:00Z',
        detectionReason: 'Health check failed twice.',
      }],
    });
    const user = userEvent.setup();
    render(<App />);

    await screen.findByText(/INC-TIMELINE-1/);
    await user.click(screen.getByRole('button', { name: 'View timeline' }));
    expect(await screen.findByText('Persisted initial health failure.')).toBeInTheDocument();

    const detailRequest = fetchMock.mock.calls.find(([url]) => (
      String(url).endsWith('/incident-lifecycle/incidents/INC-TIMELINE-1')
    ));
    expect(detailRequest[1].method).toBe('GET');
    expect(detailRequest[1].credentials).toBe('same-origin');
    expect(detailRequest[1].headers['X-PulseOps-Operator-Key']).toBeUndefined();

    const timelineRequests = () => fetchMock.mock.calls.filter(([url]) => (
      String(url).endsWith('/incident-lifecycle/incidents/INC-TIMELINE-1')
    ));
    const hideButton = screen.getByRole('button', { name: 'Hide timeline' });
    expect(hideButton).toHaveAttribute('aria-expanded', 'true');
    await user.click(hideButton);
    expect(screen.queryByText('Persisted initial health failure.')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'View timeline' }))
      .toHaveAttribute('aria-expanded', 'false');

    await user.click(screen.getByRole('button', { name: 'View timeline' }));
    expect(await screen.findByText('Persisted initial health failure.')).toBeInTheDocument();
    expect(timelineRequests()).toHaveLength(1);
  });

  it('shows a useful message when the identity provider rejects sign-in', async () => {
    window.history.replaceState({}, '', '/?authError=login_failed');
    configureSuccessfulFetch({ authenticated: false });

    render(<App />);

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Sign-in failed. Check your username/password and identity-provider configuration.',
    );
    expect(window.location.search).toBe('');
  });

  it('acknowledges eligible incidents through the supported lifecycle action', async () => {
    const fetchMock = configureSuccessfulFetch({
      authenticated: true,
      incidents: [{
        incidentId: 'INC-ACK-1',
        serviceName: 'legacy-orders',
        severity: 'HIGH',
        status: 'OPEN',
        triggeredAt: '2026-01-15T10:00:00Z',
      }],
    });
    const user = userEvent.setup();
    render(<App />);

    await screen.findByText(/INC-ACK-1/);
    await user.click(screen.getByRole('button', { name: 'Acknowledge' }));
    await user.click(screen.getAllByRole('button', { name: 'Acknowledge' })[1]);

    expect(await screen.findByText('Incident acknowledged')).toBeInTheDocument();
    const request = fetchMock.mock.calls.find(([url, options]) => (
      String(url).endsWith('/incident-lifecycle/incidents/INC-ACK-1/acknowledge')
        && options.method === 'POST'
    ));
    expect(request[1].credentials).toBe('same-origin');
    expect(request[1].headers['X-PulseOps-Operator-Key']).toBeUndefined();
  });

  it('clears only resolved incidents after confirmation and preserves active incidents', async () => {
    const resolved = {
      incidentId: 'INC-RESOLVED-1',
      serviceName: 'legacy-orders',
      severity: 'LOW',
      status: 'RESOLVED',
      triggeredAt: '2026-01-15T10:00:00Z',
    };
    const active = {
      incidentId: 'INC-ACTIVE-1',
      serviceName: 'legacy-orders',
      severity: 'HIGH',
      status: 'OPEN',
      triggeredAt: '2026-01-15T10:01:00Z',
    };
    const fetchMock = configureSuccessfulFetch({ authenticated: true, incidents: [active, resolved] });
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await screen.findByText(/INC-RESOLVED-1/);
    await user.click(screen.getByRole('button', { name: 'Clear resolved (1)' }));
    expect(await screen.findByRole('alertdialog')).toBeInTheDocument();
    expect(screen.getByText(/all associated events\/history.*cannot be undone/i)).toBeInTheDocument();
    expect(screen.getByText(/Active, open, awaiting-approval, and rejected incidents will not be affected/i)).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([, options]) => options?.method === 'DELETE')).toBe(false);

    await user.click(screen.getByRole('button', { name: 'Clear 1 resolved' }));
    expect(await screen.findByText(/Cleared 1 resolved incident/i)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText(/INC-RESOLVED-1/)).not.toBeInTheDocument());
    expect(screen.getByText(/INC-ACTIVE-1/)).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url, options]) => (
      String(url).endsWith('/incidents/resolved') && options?.method === 'DELETE'
    ))).toBe(true);
  });

  it('keeps Auto-heal and Co-Pilot Approval independent and reflects confirmed backend values', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await screen.findByRole('heading', { name: 'Service operations' });
    await user.click(await screen.findByRole('button', { name: 'Open details for legacy-orders' }));
    const autoHeal = await screen.findByRole('switch', { name: 'Auto-heal for legacy-orders' });
    const approval = screen.getByRole('switch', { name: 'Co-Pilot approval for legacy-orders' });
    expect(autoHeal).toHaveAttribute('aria-checked', 'true');
    expect(approval).toHaveAttribute('aria-checked', 'false');
    expect(autoHeal.querySelector('.ops-toggle-track')).toHaveClass('is-auto-heal', 'is-on');
    expect(approval.querySelector('.ops-toggle-track')).toHaveClass('is-violet');

    await user.click(autoHeal);
    await waitFor(() => expect(autoHeal).toHaveAttribute('aria-checked', 'false'));
    expect(approval).toHaveAttribute('aria-checked', 'false');

    await user.click(approval);
    await waitFor(() => expect(approval).toHaveAttribute('aria-checked', 'true'));
    expect(autoHeal).toHaveAttribute('aria-checked', 'false');
    expect(approval.querySelector('.ops-toggle-track')).toHaveClass('is-violet', 'is-on');

    const policyRequests = fetchMock.mock.calls.filter(([url, options]) => (
      String(url).endsWith('/policy') && options?.method === 'PATCH'
    ));
    expect(policyRequests).toHaveLength(2);
    expect(JSON.parse(policyRequests[0][1].body)).toEqual({ autoHealEnabled: false });
    expect(JSON.parse(policyRequests[1][1].body)).toEqual({ approvalRequired: true });
  });

  it('does not show a successful policy switch when the backend rejects the update', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const originalFetch = fetchMock.getMockImplementation();
    fetchMock.mockImplementation((url, options = {}) => (
      String(url).endsWith('/policy')
        ? Promise.resolve(jsonResponse({ message: 'Policy store unavailable' }, 503))
        : originalFetch(url, options)
    ));
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await screen.findByRole('heading', { name: 'Service operations' });
    await user.click(await screen.findByRole('button', { name: 'Open details for legacy-orders' }));
    const autoHeal = await screen.findByRole('switch', { name: 'Auto-heal for legacy-orders' });
    await user.click(autoHeal);

    expect((await screen.findAllByText(/Could not update Auto-heal for legacy-orders/i)).length).toBeGreaterThan(0);
    expect(autoHeal).toHaveAttribute('aria-checked', 'true');
    expect(autoHeal).not.toBeDisabled();
  });

  it('shows all replicas with individual health statuses and runtime metrics in the Simple Theme', async () => {
    const first = {
      serviceName: 'legacy-orders',
      instanceId: 'legacy-orders-instance',
      host: 'orders-host',
      hostIp: '10.0.0.9',
      port: 8091,
      pid: 2146,
      runtimeType: 'LOCAL_JVM',
      javaVersion: '17.0.12',
      javaVendor: 'Eclipse Adoptium',
      registrationState: 'REGISTERED',
      availability: 'HEALTHY',
      lastHeartbeatAt: '2026-01-15T10:00:00Z',
      health: { state: 'UP', checkedAt: '2026-01-15T09:59:55Z' },
      diagnostics: { observabilityState: 'AVAILABLE' },
    };
    const second = {
      ...first,
      instanceId: 'legacy-orders-instance-2',
      host: 'orders-host-2',
      hostIp: '10.0.0.10',
      port: 8092,
      pid: 2147,
      availability: 'STALE',
      diagnostics: { observabilityState: 'STALE' },
    };
    const fetchMock = configureSuccessfulFetch({
      authenticated: true,
      controlPlaneServices: [{
        serviceName: 'legacy-orders',
        state: 'HEALTHY',
        instanceCount: 2,
        healthyInstances: 1,
        instances: [first, second],
      }],
      snapshots: {
        [first.instanceId]: {
          instanceId: first.instanceId,
          collectedAt: first.lastHeartbeatAt,
          metrics: { 'jvm.memory.heap.used.bytes': 1_048_576, 'jvm.threads.live': 8 },
        },
        [second.instanceId]: {
          instanceId: second.instanceId,
          collectedAt: second.lastHeartbeatAt,
          metrics: { 'jvm.memory.heap.used.bytes': 2_097_152, 'jvm.threads.live': 12 },
        },
      },
    });
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await user.click(await screen.findByRole('button', { name: 'Open details for legacy-orders' }));
    await screen.findByText('Instances (2)');
    const staleInstance = await screen.findByText('legacy-orders-instance-2');
    expect(staleInstance.closest('.po-instance-card')).toHaveTextContent('Stale');
    expect(screen.getAllByText('Stale').length).toBeGreaterThan(0);

    await user.click(screen.getByRole('button', { name: /expand details for instance legacy-orders-instance$/i }));
    expect(await screen.findByText('1.0 MiB')).toBeInTheDocument();
    expect(screen.getAllByText('Runtime & Threads')).toHaveLength(1);
    expect(screen.getByText('orders-host-2:8092')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes(`/observability/snapshots/${encodeURIComponent(second.instanceId)}`))).toBe(true);
  });

  it('shows resolved-clear API failures in the confirmation dialog without claiming success', async () => {
    const resolved = {
      incidentId: 'INC-RESOLVED-FAIL',
      serviceName: 'legacy-orders',
      severity: 'LOW',
      status: 'RESOLVED',
      triggeredAt: '2026-01-15T10:00:00Z',
    };
    const fetchMock = configureSuccessfulFetch({ authenticated: true, incidents: [resolved] });
    const originalFetch = fetchMock.getMockImplementation();
    fetchMock.mockImplementation((url, options = {}) => (
      String(url).endsWith('/incidents/resolved') && options.method === 'DELETE'
        ? Promise.resolve(jsonResponse({ message: 'Delete denied' }, 503))
        : originalFetch(url, options)
    ));
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await screen.findByText(/INC-RESOLVED-FAIL/);
    await user.click(screen.getByRole('button', { name: 'Clear resolved (1)' }));
    await user.click(screen.getByRole('button', { name: 'Clear 1 resolved' }));

    expect((await screen.findAllByText(/503 Service Unavailable/i)).length).toBeGreaterThan(0);
    expect(screen.getByRole('alertdialog')).toBeInTheDocument();
    expect(screen.getByText(/INC-RESOLVED-FAIL/)).toBeInTheDocument();
    expect(screen.queryByText(/Cleared 1 resolved incident/i)).not.toBeInTheDocument();
  });

  it('ends the server session from Operations before returning to the login screen', async () => {
    const fetchMock = configureSuccessfulFetch();
    const user = userEvent.setup();
    render(<ProductDashboard />);
    await connect(user);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: /log out/i }));

    expect(await screen.findByRole('link', { name: /sign in with identity provider/i })).toBeInTheDocument();
    const logoutRequest = fetchMock.mock.calls.find(([, options]) => options?.method === 'DELETE');
    expect(logoutRequest[1].credentials).toBe('same-origin');
    expect(logoutRequest[1].headers['X-XSRF-TOKEN']).toBe('test-csrf-token');
  });

  it('returns to the login screen when Operations encounters an expired session (401)', async () => {
    const fetchMock = configureSuccessfulFetch({ authenticated: true });
    const originalFetch = fetchMock.getMockImplementation();
    fetchMock.mockImplementation((url, options = {}) => {
      if (String(url).endsWith('/registry/services')) {
        return Promise.resolve(jsonResponse({}, 401));
      }
      return originalFetch(url, options);
    });
    render(<ProductDashboard />);

    expect(await screen.findByText(/session expired or was invalidated/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /sign in with identity provider/i })).toBeInTheDocument();
  });

  it('allows minimizing and expanding the Operator action history section', async () => {
    configureSuccessfulFetch({
      authenticated: true,
      actionHistory: [{
        occurredAt: '2026-01-15T10:00:00Z',
        actor: 'admin-user',
        actionType: 'LATENCY',
        target: 'order-service',
        successful: true,
        httpStatus: 200,
        request: { type: 'LATENCY', value: 4000 },
        outcome: { latencyMs: 4000 },
      }],
    });
    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    const section = document.getElementById('ops-action-history');
    const content = document.getElementById('ops-action-history-content');
    const toggle = Array.from(section.querySelectorAll('button'))
      .find((button) => button.getAttribute('aria-controls') === 'ops-action-history-content');

    expect(toggle).toHaveTextContent('Minimize');
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(content).toBeVisible();

    await user.click(toggle);
    expect(toggle).toHaveTextContent('Expand');
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(content).not.toBeVisible();

    await user.click(toggle);
    expect(toggle).toHaveTextContent('Minimize');
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(content).toBeVisible();
  });

  it('skips automatic snapshot polling for STOPPED or MISSING observability instances', async () => {
    const fetchMock = configureSuccessfulFetch({
      authenticated: true,
      services: [],
      controlPlaneServices: [
        {
          serviceName: 'legacy-orders',
          state: 'STOPPED',
          instanceCount: 2,
          healthyInstances: 0,
          instances: [
            {
              serviceName: 'legacy-orders',
              instanceId: 'stopped-instance-1',
              host: 'orders-host',
              hostIp: '127.0.0.1',
              port: 8089,
              pid: 0,
              runtimeType: 'SYSTEMD',
              registrationState: 'DEREGISTERED',
              availability: 'STOPPED',
              diagnostics: { observabilityState: 'MISSING', metrics: false },
            },
            {
              serviceName: 'legacy-orders',
              instanceId: 'missing-metrics-instance-2',
              host: 'orders-host',
              hostIp: '127.0.0.1',
              port: 8090,
              pid: 123,
              runtimeType: 'DOCKER',
              registrationState: 'REGISTERED',
              availability: 'HEALTHY',
              diagnostics: { observabilityState: 'MISSING', metrics: false },
            },
          ],
        },
      ],
    });
    render(<App />);

    await waitFor(() => expect(document.querySelector('.ops-workspace')).toBeInTheDocument());
    await screen.findByRole('button', { name: /open details for legacy-orders/i });

    const snapshotUrls = fetchMock.mock.calls
      .map(([url]) => String(url))
      .filter((url) => url.includes('/observability/snapshots/'));
    expect(snapshotUrls).toEqual([]);
  });
});
