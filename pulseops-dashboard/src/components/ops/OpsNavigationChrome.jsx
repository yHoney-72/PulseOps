import { LogOut, RefreshCw } from 'lucide-react';
import BrandMark from '../../BrandMark.jsx';
import { NAVIGATION_ITEMS } from './opsFormatters.js';

export function OpsNavigationChrome({
  embedded,
  activeNavigation,
  activeCount,
  connectionStatus,
  connectionLabel,
  operatorName,
  role,
  refreshing,
  onNavigate,
  onRefresh,
  onLogout,
}) {
  if (embedded) return null;

  return (
    <>
      <aside className="ops-sidebar">
        <div className="ops-sidebar-brand">
          <span className="ops-sidebar-mark"><BrandMark size={20} /></span>
          <span><strong>PulseOps</strong><small>Control panel</small></span>
        </div>
        <p className="ops-sidebar-label">Workspace</p>
        <nav className="ops-sidebar-nav" aria-label="Main navigation">
          {NAVIGATION_ITEMS.map(({ id, label, icon: Icon }) => (
            <button
              type="button"
              key={id}
              className={`ops-sidebar-link${activeNavigation === id ? ' is-active' : ''}`}
              aria-current={activeNavigation === id ? 'page' : undefined}
              onClick={() => onNavigate(id)}
            >
              <Icon size={16} aria-hidden="true" />
              <span>{label}</span>
              {id === 'ops-incidents' && activeCount > 0 && <small>{activeCount}</small>}
            </button>
          ))}
        </nav>
        <div className="ops-sidebar-footer">
          <div className="ops-sidebar-connection">
            <span className={`ops-sidebar-status is-${connectionStatus}`} />
            <span><strong>PulseOps</strong><small>{connectionLabel}</small></span>
          </div>
        </div>
      </aside>

      <header className="ops-topbar">
        <div className="ops-topbar-brand">
          <span className="ops-brand-icon" aria-hidden="true"><BrandMark size={20} /></span>
          <div>
            <p className="product-eyebrow">Control panel</p>
            <h1>Operations Console</h1>
          </div>
        </div>
        <div className="ops-heading-actions">
          <span className="ops-operator-identity">{operatorName || 'Operator'} · {role}</span>
          <button
            type="button"
            className="product-button"
            onClick={onRefresh}
            disabled={refreshing}
            aria-label="Refresh operations data"
          >
            <RefreshCw size={15} className={refreshing ? 'ops-spin' : ''} />
            {refreshing ? 'Refreshing…' : 'Refresh'}
          </button>
          <button type="button" className="product-button" onClick={onLogout}>
            <LogOut size={15} /> Log out
          </button>
        </div>
      </header>
    </>
  );
}
