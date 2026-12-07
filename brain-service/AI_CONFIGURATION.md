# Brain Service AI configuration

Brain Service includes an opt-in diagnosis client selected by `pulseops.ai.provider`.
It supports `google-gemini` through the Google GenAI SDK and `openai-compatible` through
Spring `RestClient` using the chat-completions API. Spring AI supplies MCP operations
client functionality; diagnosis uses the provider adapters directly.

## Configuration boundary

Configure provider credentials on Brain Service, not in consumer applications. Provider
API keys remain deployment-managed and are never accepted or returned by dashboard APIs.
Non-secret provider settings can be edited by an ADMIN user at runtime and are persisted
in Brain Service's database. Supported environment variables for initial/default
configuration are:

| Variable | Purpose | Default |
|---|---|---|
| `PULSEOPS_AI_ENABLED` | Enables diagnosis and provider verification | `false` |
| `PULSEOPS_AI_PROVIDER` | `google-gemini` or `openai-compatible` | `google-gemini` |
| `PULSEOPS_AI_MODEL` | Model identifier sent to the provider | `gemini-3.5-flash-lite` |
| `PULSEOPS_AI_API_KEY` | Provider credential; use a secret manager | unset |
| `PULSEOPS_AI_BASE_URL` | Optional Gemini endpoint override; required for OpenAI-compatible | unset |
| `PULSEOPS_AI_TEMPERATURE` | Generation temperature from 0.0 through 2.0 | `0.0` |
| `PULSEOPS_AI_CONNECT_TIMEOUT` | Connection timeout | `10s` |
| `PULSEOPS_AI_RESPONSE_TIMEOUT` | Provider response timeout | `90s` |

`GEMINI_API_KEY` remains a backward-compatible fallback for the provider key. For
OpenAI-compatible services, `PULSEOPS_AI_BASE_URL` is the API base URL (for example
`https://api.openai.com/v1` or a trusted local OpenAI-compatible endpoint). The client
adds `/chat/completions` unless that path is already present.

The endpoint validator permits HTTP or HTTPS URLs with a hostname, but rejects embedded
URL credentials, query strings, and fragments. Prefer HTTPS for remote providers; HTTP
is intended for trusted local development endpoints.

## Dashboard and verification API

The product dashboard's **AI configuration** page shows the configured provider/model
and whether a key and custom endpoint are configured. It never displays endpoint values
or credentials. ADMIN users can change enabled state, provider, model, base URL,
temperature, and timeouts; the change is applied at runtime and persisted. Provider
credentials remain in deployment-managed secrets. The page can run a minimal real
provider request against the currently configured model.

Authenticated API:

| Method and path | Behavior |
|---|---|
| `GET /api/v1/ai/configuration` | Returns enabled state, provider/model, secret-presence flags, temperature, and timeout values; never returns key or endpoint. |
| `PUT /api/v1/ai/configuration` | Updates non-secret settings and persists/reloads the runtime client. It accepts no API key. |
| `POST /api/v1/ai/configuration/verify` | Sends a minimal non-incident prompt to the configured model and reports success or a sanitized failure category. |

OIDC access is role-based: VIEWER/OPERATOR/ADMIN may read configuration, only ADMIN may
update it, and OPERATOR/ADMIN may verify the provider. Browser-session mutations require
the CSRF token returned by `GET /api/v1/auth/session`. The service-account operator key
provides OPERATOR-level access and cannot update settings. Verification does not create
incidents, collect service evidence, or initiate remediation. It uses the configured
provider/model exactly once (no model fallback) and is bounded by the configured
provider timeout. Provider error bodies and credentials are not returned.

## Security and limitations

Keep provider keys in a deployment secret store or protected environment, restrict who
can inspect Brain Service process configuration, use HTTPS for remote endpoints, and
restrict local endpoint networking to trusted destinations. Dashboard users authenticate
through OIDC and receive VIEWER/OPERATOR/ADMIN roles; the service-account key does not
provide an individual human identity. Historical observability snapshots are persisted
for seven days; the latest snapshot cache remains in-memory.

## Runtime notes

- Unit/integration coverage verifies both Gemini and OpenAI-compatible adapters, runtime settings persistence, and configuration verification.
- Note: Google's `gemini-2.5-*` models may return HTTP `404` depending on API availability and `gemini-3.8-flash` can exceed short timeouts; Brain Service defaults and fallback order prioritize `gemini-3.5-flash-lite` and `gemini-3.5-flash`.
- Diagnosis proposals that include `hasCodeFix=true` and `patchedSnippet` enter the Co-Pilot approval queue when both `autoHealEnabled` and `approvalRequired` are active, with `DRY_RUN=true` default and `DISABLED_UNSANDBOXED_EXECUTION` failing closed when `dry-run=false`.
