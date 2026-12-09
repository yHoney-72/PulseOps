import { useEffect, useState } from 'react';
import { AlertCircle, CircleHelp, ShieldCheck } from 'lucide-react';
import OperationsConsole from './OperationsConsole.jsx';
import BrandMark from './BrandMark.jsx';
import { createControlPlaneClient, setControlPlaneCsrfToken } from './controlPlaneApi.js';
import './ProductDashboard.css';

const OPERATIONS_HASH = '#/operations';
const apiClient = createControlPlaneClient();

function normalizeOperationsUrl() {
  if (new URLSearchParams(window.location.search).get('view') === 'operations') {
    window.history.replaceState({}, '', window.location.pathname);
  }
  if (window.location.hash !== OPERATIONS_HASH) {
    window.location.hash = OPERATIONS_HASH;
  }
}

export default function ProductDashboard() {
  const [authChecking, setAuthChecking] = useState(true);
  const [authConfigured, setAuthConfigured] = useState(false);
  const [credentialError, setCredentialError] = useState(() => (
    new URLSearchParams(window.location.search).get('authError') === 'login_failed'
      ? 'Sign-in failed. Check your username/password and identity-provider configuration.'
      : ''
  ));
  const [oidcEnabled, setOidcEnabled] = useState(false);
  const [demoEnabled, setDemoEnabled] = useState(false);
  const [launchingDemo, setLaunchingDemo] = useState(false);
  const [operator, setOperator] = useState(null);

  useEffect(() => {
    let active = true;
    const url = new URL(window.location.href);
    if (url.searchParams.get('authError') === 'login_failed') {
      url.searchParams.delete('authError');
      window.history.replaceState({}, '', `${url.pathname}${url.search}${url.hash}`);
    }
    fetch('/api/v1/auth/session', { credentials: 'same-origin' })
      .then(async (response) => {
        const status = await response.json().catch(() => ({}));
        if (!active) return;
        setControlPlaneCsrfToken(status.csrfToken);
        setOidcEnabled(Boolean(status.oidcEnabled));
        setDemoEnabled(Boolean(status.demoEnabled));
        if (response.ok && status.authenticated) {
          setAuthConfigured(true);
          setOperator({ user: status.user, roles: status.roles || [] });
        } else if (response.status !== 401) {
          setCredentialError(`Could not verify the PulseOps session (${response.status}).`);
        }
      })
      .catch(() => {
        if (active) setCredentialError('PulseOps is unavailable. Check the connection and try again.');
      })
      .finally(() => {
        if (active) setAuthChecking(false);
      });
    const expireSession = () => {
      setAuthConfigured(false);
      setOperator(null);
      setCredentialError('Your operator session expired or was invalidated. Connect again to continue.');
    };
    window.addEventListener('pulseops:session-expired', expireSession);
    return () => {
      active = false;
      window.removeEventListener('pulseops:session-expired', expireSession);
    };
  }, []);

  useEffect(() => {
    if (!authConfigured) return undefined;
    normalizeOperationsUrl();
    window.addEventListener('hashchange', normalizeOperationsUrl);
    return () => window.removeEventListener('hashchange', normalizeOperationsUrl);
  }, [authConfigured]);

  const launchDemo = async () => {
    setLaunchingDemo(true);
    setCredentialError('');
    try {
      const status = await apiClient.startDemoSession();
      if (status?.csrfToken) {
        setControlPlaneCsrfToken(status.csrfToken);
      }
      if (status?.authenticated) {
        setAuthConfigured(true);
        setOperator({ user: status.user || 'portfolio-demo', roles: status.roles || ['OPERATOR'] });
      }
    } catch (error) {
      setCredentialError(error.message || 'Could not start the portfolio demo session.');
    } finally {
      setLaunchingDemo(false);
    }
  };

  const disconnect = async () => {
    try {
      await apiClient.logout();
    } catch (error) {
      setCredentialError(error.message || 'Could not securely end the operator session.');
      return;
    }
    setAuthConfigured(false);
    setOperator(null);
    setCredentialError('');
    if (window.location.hash !== '#/') {
      window.location.hash = '#/';
    }
  };

  if (authChecking) {
    return <main className="product-auth-screen"><div className="product-state-card" role="status"><span className="product-spinner" />Checking operator session…</div></main>;
  }

  if (!authConfigured) {
    return (
      <main className="product-auth-screen">
        <section className="product-auth-card">
          <BrandMark size={22} className="product-brand-mark" />
          <p className="product-eyebrow">PulseOps control panel</p>
          <h1>Connect to PulseOps</h1>
          <p className="product-subtitle">Sign in through your organization’s identity provider. Operator identity and roles are supplied by OIDC; the shared service key is never used as a dashboard credential.</p>
          {credentialError && <p className="product-form-error" role="alert">{credentialError}</p>}
          {oidcEnabled ? (
            <a className="product-button product-button-primary" href="/oauth2/authorization/pulseops">
              <ShieldCheck size={16} /> Sign in with identity provider
            </a>
          ) : demoEnabled ? (
            <button
              type="button"
              className="product-button product-button-primary"
              disabled={launchingDemo}
              onClick={launchDemo}
            >
              <ShieldCheck size={16} /> {launchingDemo ? 'Launching demo…' : 'Launch Portfolio Demo'}
            </button>
          ) : (
            <div className="product-form-error" role="status">OIDC sign-in is unavailable because Brain Service has not been configured with an identity provider.</div>
          )}
          <p className="product-security-note"><CircleHelp size={14} /> Your HttpOnly session cookie expires after inactivity. Access is read-only for VIEWER, operational for OPERATOR, and administrative for ADMIN. Consumer registration uses a separate key.</p>
        </section>
      </main>
    );
  }

  return (
    <>
      {credentialError && (
        <div className="product-error" role="alert">
          <AlertCircle size={18} />
          <div><strong>Session action failed</strong><p>{credentialError}</p></div>
        </div>
      )}
      <OperationsConsole onLogout={disconnect} role={operator?.roles?.[0] || 'VIEWER'} operatorName={operator?.user} />
    </>
  );
}
