# Getting Started

## Run PulseOps locally

The Brain Service and dashboard are served from this application at
`http://localhost:8084` by default. Start local PostgreSQL first; from this project, the
included `compose.yaml` starts it with `docker compose up -d postgres`. Then run
`./mvnw spring-boot:run`. Set `PULSEOPS_DB_URL`, `PULSEOPS_DB_USERNAME`, and
`PULSEOPS_DB_PASSWORD` in the environment before starting Compose; the database
password has no committed default. Set `PULSEOPS_DB_URL` and `PULSEOPS_DB_USERNAME`
if your local database uses different connection details.

When started with `brain-service` as the working directory, Spring also reads the optional
local `.env` file. Environment variables supplied by the process take precedence.

Brain Service binds to `127.0.0.1:8084` by default so local JVM development stays on
loopback. For local Docker consumers connecting via `host.docker.internal`, configure a
specific reachable `PULSEOPS_SERVER_ADDRESS` (or `0.0.0.0` with a host firewall;
exposing on every interface requires appropriate access controls). The starter detects
local Docker consumers and selects `http://host.docker.internal:8084` automatically; on
Linux, containers need a `host.docker.internal:host-gateway` mapping. Brain Service also
needs to reach each consumer's advertised health and logs URLs. Set the same non-empty
`PULSEOPS_API_KEY` on Brain Service and each consumer; missing keys fail closed.

The dashboard is served from Brain Service's packaged static resources at
`http://localhost:8084/`. Brain Service's Maven `generate-resources` phase builds the
React/Vite dashboard from `../pulseops-dashboard` into `src/main/resources/static`
before every Maven build, so run Maven from this directory after dashboard changes.
Node.js/npm and the dashboard npm dependencies must be installed. The live Operations
workspace continues to use Brain Service APIs; Fleet telemetry demo actions remain
local simulations.

## Local OIDC sign-in with Keycloak

The dashboard requires an identity provider for browser sign-in. For local development,
the Compose file includes Keycloak, published only on `127.0.0.1:8086`. Give its admin
account a private password and start it:

```sh
export KEYCLOAK_ADMIN_USERNAME=admin
export KEYCLOAK_ADMIN_PASSWORD='<private local Keycloak admin password>'
docker compose up -d keycloak
```

Open `http://localhost:8086`, sign in to the Keycloak admin console, create a realm named
`pulseops`, then create an **OpenID Connect** client named `pulseops-dashboard`. Enable
client authentication and standard flow. Set its valid redirect URI to
`http://localhost:8084/login/oauth2/code/pulseops` and its web origin to
`http://localhost:8084`. Copy the generated client secret.

In the `pulseops` realm, create a client scope named `groups` with a **Group Membership**
protocol mapper. Set the token claim name to `groups`, turn off full group path, and enable
the mapper for the ID token and user info. Add this scope as a default client scope to
`pulseops-dashboard`. Create a user, set its password, create a group named `ADMIN`, and
assign that user to the group. The service reads the `groups` claim by default; set
`PULSEOPS_OIDC_ROLE_CLAIM` if your provider uses a different claim.

Before starting Brain Service, set the OIDC settings in the same process environment:

```sh
export PULSEOPS_OIDC_ENABLED=true
export PULSEOPS_OIDC_ISSUER_URI=http://localhost:8086/realms/pulseops
export PULSEOPS_OIDC_CLIENT_ID=pulseops-dashboard
export PULSEOPS_OIDC_CLIENT_SECRET='<client secret copied from Keycloak>'
export PULSEOPS_OIDC_ROLE_CLAIM=groups
export PULSEOPS_OIDC_ADMIN_GROUPS=ADMIN
./mvnw spring-boot:run
```

Restart Brain Service if it was already running. Then open `http://localhost:8084` and
choose **Sign in with OIDC**. Keycloak's realm and accounts persist in the
`keycloak-data` Compose volume. This local `start-dev` Keycloak setup is for development,
not internet-facing production use.

The control plane starts with AI diagnosis disabled and automatic remediation in
dry-run mode. Service registration, health polling, and the dashboard work without
Gemini credentials. The dashboard and startup logs show the configured AI and
dry-run status.

## AI provider configuration

The service supports the Google Gemini Generative Language API (`google-gemini`) and
OpenAI-compatible chat-completions APIs (`openai-compatible`), including private or
local servers that implement that protocol. It does not claim compatibility with
providers using another protocol or with endpoints that do not return the expected
structured chat response.

Configure the integration with environment variables; do not put credentials in
source control:

```text
PULSEOPS_AI_ENABLED=false
PULSEOPS_AI_PROVIDER=google-gemini
GEMINI_API_KEY=your-key
PULSEOPS_AI_MODEL=gemini-3.5-flash-lite
PULSEOPS_AI_BASE_URL=
PULSEOPS_AI_CONNECT_TIMEOUT=10s
PULSEOPS_AI_RESPONSE_TIMEOUT=90s
```

To use Gemini for incident diagnosis and root-cause analysis, set `GEMINI_API_KEY`
or `PULSEOPS_AI_API_KEY` in the Brain Service process environment and set
`PULSEOPS_AI_ENABLED=true`. Do not put a real key in source control. The key is
never printed in startup or provider failure logs. Diagnosis calls send incident
evidence to the configured provider and require outbound network access. The model
does not get remediation tools; the Brain Service policy engine gates actions.

For OpenAI-compatible services, set `PULSEOPS_AI_PROVIDER=openai-compatible`,
`PULSEOPS_AI_BASE_URL` to the API root (for example `https://api.openai.com/v1`),
and `PULSEOPS_AI_MODEL` to a model available there. The service appends
`/chat/completions`, sends the configured key as a bearer token, and sends the
incident fields included in the request to the selected external provider.
The model is never granted application tools or remediation access. Optional, explicit
Brain Service operations can call the PulseOps MCP server for health and metric evidence
without exposing restart tools to the model.

## PulseOps MCP operations

MCP is optional and disabled by default. Set `PULSEOPS_MCP_ENABLED=true` and
`PULSEOPS_MCP_URL` (default
`http://localhost:8085`) to enable the Brain Service's explicit
`GET /api/v1/operations/health?serviceName=...` and
`GET /api/v1/operations/metric?serviceName=...&metricName=...` endpoints. The client uses
the installed Spring AI 1.0.3 MCP SDK over SSE, applies `PULSEOPS_MCP_TIMEOUT` (default
`10s`), and returns safe unavailable messages when the MCP server cannot be reached.
Configuration is disabled by default. Diagnosis requests do not automatically execute
MCP tools and cannot request service restarts.

### Reference Documentation

For further reference, please consider the following sections:

* [Official Apache Maven documentation](https://maven.apache.org/guides/index.html)
* [Spring Boot Maven Plugin Reference Guide](https://docs.spring.io/spring-boot/4.1.2/maven-plugin)
* [Create an OCI image](https://docs.spring.io/spring-boot/4.1.2/maven-plugin/build-image.html)
* [Spring Boot Actuator](https://docs.spring.io/spring-boot/4.1.2/reference/actuator/index.html)
* [Validation](https://docs.spring.io/spring-boot/4.1.2/reference/io/validation.html)
* [Spring Web](https://docs.spring.io/spring-boot/4.1.2/reference/web/servlet.html)

### Guides

The following guides illustrate how to use some features concretely:

* [Building a RESTful Web Service with Spring Boot Actuator](https://spring.io/guides/gs/actuator-service/)
* [Validation](https://spring.io/guides/gs/validating-form-input/)
* [Building a RESTful Web Service](https://spring.io/guides/gs/rest-service/)
* [Serving Web Content with Spring MVC](https://spring.io/guides/gs/serving-web-content/)
* [Building REST services with Spring](https://spring.io/guides/tutorials/rest/)

### Maven Parent overrides

Due to Maven's design, elements are inherited from the parent POM to the project POM.
While most of the inheritance is fine, it also inherits unwanted elements like `<license>` and `<developers>` from the
parent.
To prevent this, the project POM contains empty overrides for these elements.
If you manually switch to a different parent and actually want the inheritance, you need to remove those overrides.
