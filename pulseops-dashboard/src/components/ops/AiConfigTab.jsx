import { AlertTriangle, Bot, RefreshCw } from 'lucide-react';
import { formatTimestamp } from './opsFormatters.js';

export default function AiConfigTab({
  isLoadingInitial,
  aiConfiguration,
  isAdmin,
  aiSettingsForm,
  setAiSettingsForm,
  aiSettingsSaving,
  aiSettingsError,
  saveAiConfiguration,
  verifyAiConfiguration,
  aiVerifying,
  aiVerification,
  aiVerificationError,
  sectionError,
  connectionStatus,
  refreshing,
  onRetry,
}) {
  return (
    <section id="ops-ai-configuration" className="product-section ops-card-section ops-ai-configuration">
      <div className="product-section-heading">
        <div>
          <h2>AI configuration</h2>
          <p>Read the provider settings configured on Brain Service and verify the live connection.</p>
        </div>
      </div>
      {isLoadingInitial && !aiConfiguration ? (
        <div className="ops-state-box" role="status">
          <span className="product-spinner" />
          <strong>Loading AI configuration</strong>
          <span>Reading the current Brain Service provider configuration.</span>
        </div>
      ) : aiConfiguration ? (
        <div className="ops-ai-configuration-grid">
          <div className="ops-ai-facts">
            <div><span>Diagnosis</span><strong>{aiConfiguration.enabled ? 'Enabled' : 'Disabled'}</strong></div>
            <div><span>Provider</span><strong>{aiConfiguration.provider || 'Not reported'}</strong></div>
            <div><span>Model</span><strong>{aiConfiguration.model || 'Not reported'}</strong></div>
            <div><span>Provider key</span><strong>{aiConfiguration.apiKeyConfigured ? 'Configured' : 'Not configured'}</strong></div>
            <div><span>Custom endpoint</span><strong>{aiConfiguration.customEndpointConfigured ? 'Configured' : 'Not configured'}</strong></div>
            <div><span>Temperature</span><strong>{aiConfiguration.temperature}</strong></div>
            <div><span>Connect timeout</span><strong>{aiConfiguration.connectTimeoutMs} ms</strong></div>
            <div><span>Response timeout</span><strong>{aiConfiguration.responseTimeoutMs} ms</strong></div>
          </div>
          {isAdmin && aiSettingsForm && (
            <form className="ops-ai-settings-form" onSubmit={saveAiConfiguration}>
              <strong>Edit non-secret settings</strong>
              <p>Provider credentials remain in deployment-managed secrets. Blank endpoint keeps the currently configured URL.</p>
              <label><input type="checkbox" checked={aiSettingsForm.enabled} onChange={(event) => setAiSettingsForm((current) => ({ ...current, enabled: event.target.checked }))} /> Enable AI diagnosis</label>
              <label>Provider
                <select value={aiSettingsForm.provider} onChange={(event) => setAiSettingsForm((current) => ({ ...current, provider: event.target.value }))}>
                  <option value="google-gemini">Google Gemini</option>
                  <option value="openai-compatible">OpenAI-compatible</option>
                </select>
              </label>
              {aiSettingsForm.provider === 'openai-compatible' && (
                <label>Endpoint URL
                  <input type="url" value={aiSettingsForm.baseUrl} placeholder={aiConfiguration.customEndpointConfigured ? 'Configured value hidden; blank keeps it' : 'https://provider.example/v1'} onChange={(event) => setAiSettingsForm((current) => ({ ...current, baseUrl: event.target.value }))} />
                </label>
              )}
              <label>Model
                <input required maxLength={200} value={aiSettingsForm.model} onChange={(event) => setAiSettingsForm((current) => ({ ...current, model: event.target.value }))} />
              </label>
              <label>Temperature
                <input required type="number" min="0" max="2" step="0.05" value={aiSettingsForm.temperature} onChange={(event) => setAiSettingsForm((current) => ({ ...current, temperature: event.target.value }))} />
              </label>
              <label>Connect timeout (ms)
                <input required type="number" min="1" value={aiSettingsForm.connectTimeoutMs} onChange={(event) => setAiSettingsForm((current) => ({ ...current, connectTimeoutMs: event.target.value }))} />
              </label>
              <label>Response timeout (ms)
                <input required type="number" min="1" value={aiSettingsForm.responseTimeoutMs} onChange={(event) => setAiSettingsForm((current) => ({ ...current, responseTimeoutMs: event.target.value }))} />
              </label>
              {aiSettingsError && <p className="product-form-error" role="alert">{aiSettingsError}</p>}
              <button type="submit" className="product-button product-button-primary" disabled={aiSettingsSaving || connectionStatus !== 'connected'}>{aiSettingsSaving ? 'Saving…' : 'Save AI settings'}</button>
            </form>
          )}
          <div className="ops-ai-verification">
            <strong>Provider verification</strong>
            <p>This sends the Brain Service's minimal verification request using its configured provider. Credentials and provider response content are not shown.</p>
            <button
              type="button"
              className="product-button product-button-primary ops-ai-verify-button"
              onClick={() => void verifyAiConfiguration()}
              disabled={!isAdmin || aiVerifying || connectionStatus !== 'connected'}
            >
              {aiVerifying ? 'Verifying…' : 'Verify provider connection'}
            </button>
            {!aiConfiguration.enabled && <small>AI diagnosis is disabled; verification will report the configured provider state.</small>}
            {aiVerification && (
              <div className={`ops-ai-result${aiVerification.success ? ' is-success' : ' is-error'}`} role={aiVerification.success ? 'status' : 'alert'}>
                <strong>{aiVerification.success ? 'Provider verified' : 'Provider verification failed'}</strong>
                <span>{aiVerification.message}</span>
                {aiVerification.checkedAt && <small>Checked {formatTimestamp(aiVerification.checkedAt)}</small>}
              </div>
            )}
            {aiVerificationError && !aiVerification && (
              <div className="product-inline-error" role="alert">
                <AlertTriangle size={14} /><span>{aiVerificationError}</span>
              </div>
            )}
          </div>
        </div>
      ) : (
        <div className="ops-state-box">
          <Bot size={20} />
          <strong>{sectionError ? 'AI configuration could not be loaded' : 'AI configuration unavailable'}</strong>
          <span>{sectionError || 'Brain Service has not returned AI configuration.'}</span>
          <button type="button" className="product-button product-button-small" disabled={refreshing} onClick={onRetry}>
            <RefreshCw size={13} className={refreshing ? 'ops-spin' : ''} /> Retry
          </button>
        </div>
      )}
      {aiVerificationError && aiVerification && (
        <div className="product-inline-error" role="alert">
          <AlertTriangle size={14} /><span>{aiVerificationError}</span>
        </div>
      )}
      {sectionError && aiConfiguration && (
        <div className="product-inline-error" role="alert">
          <AlertTriangle size={14} /><span>{sectionError} The last successfully loaded configuration is preserved.</span>
        </div>
      )}
    </section>
  );
}
