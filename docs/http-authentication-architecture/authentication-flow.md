---
title: HTTP authentication flow
description: Token and OAuth request flows, OAuth configuration, signing keys and exchange reuse.
---

# HTTP authentication flow

## Authentication Flow

### 1. Client Configuration

For SonarQube tokens, clients configure the HTTP endpoint using the preferred `Authorization: Bearer` header:

```json
{
  "servers": {
    "sonarqube-http": {
      "url": "http://<host>:<port>/mcp",
      "headers": {
        "Authorization": "Bearer your-sonarqube-token"
      }
    }
  }
}
```

> **Deprecated**: The `SONARQUBE_TOKEN` request header is still accepted but will be removed in a future version. Migrate to `Authorization: Bearer <token>`.

### 2. Token Request Flow

```
1. Client sends HTTP POST with headers
   └─> Authorization: Bearer squ_abc123     (required, preferred)
   │   OR SONARQUBE_TOKEN: squ_abc123       (deprecated, backward compat)
   └─> SONARQUBE_ORG: my-org               (optional, SQC only)
   └─> SONARQUBE_TOOLSETS: issues,rules    (optional, per-request override)
   └─> SONARQUBE_READ_ONLY: true           (optional, per-request override)

2. McpSecurityFilter validates security
   ├─> Allow OPTIONS preflight without authentication (enables CORS handshake)
   ├─> Check Origin header
   ├─> Set CORS headers
   └─> Pass to next filter

3. AuthenticationFilter intercepts request
   ├─> Extract token from Authorization: Bearer header (preferred)
   │   OR fall back to deprecated SONARQUBE_TOKEN header (logs a warning)
   ├─> Reject with 401 if no valid token found
   ├─> Reject SONARQUBE_ORG headers when a deprecated server organization is configured
   ├─> Validate SONARQUBE_READ_ONLY header (must be 'true' or 'false' if present)
   └─> Store one trusted HttpRequestAuthentication and pass to servlet if all checks pass

4. HttpServletStatelessServerTransport processes request
   ├─> contextExtractor reads the selected token from the trusted authentication result,
   │   plus SONARQUBE_ORG, SONARQUBE_TOOLSETS, and SONARQUBE_READ_ONLY headers
   ├─> Apply the configured server organization, otherwise the optional request header
   ├─> Creates McpTransportContext with all extracted values
   ├─> Parse JSON-RPC message
   └─> Dispatch to PerRequestToolFilteringHandler

5. PerRequestToolFilteringHandler
   ├─> Read SONARQUBE_TOOLSETS and SONARQUBE_READ_ONLY from McpTransportContext
   ├─> Delegate tools/list to SDK filtering and reject disallowed tools/call requests
   └─> Preserve organization-aware schemas when no organization header is set

6. Tool execution - tools/call (ServerApiProvider.get())
   ├─> Read McpTransportContext from ThreadLocal
   ├─> Extract CONTEXT_TOKEN_KEY value
   ├─> Resolve org: optional request header; otherwise tool argument
   ├─> Create ServerApi with client's token and resolved org
   └─> Call SonarQube API
```

### 3. Automatic Authentication

Without supported OAuth settings, HTTP/HTTPS preserves existing token authentication for SonarQube Cloud and Server. With complete OAuth configuration, the same endpoint accepts token and OAuth clients. Any supplied supported OAuth key, including metadata/cache settings and blank environment/JVM-property values, triggers complete configuration validation. Effectively blank or partial configuration fails startup. OAuth configuration is supported only for SonarQube Cloud; stdio is unchanged.

When OAuth is enabled, one valid Authorization header is authoritative, including when a legacy header is also supplied. Malformed or duplicate selected credentials are rejected without fallback. Tokens containing `.` or starting with `eyJ` are OAuth candidates and must pass full OAuth verification. The candidate rule only selects verification; no claim is trusted before signature verification. Legacy opaque tokens remain accepted when Authorization is absent, but OAuth candidates cannot use the legacy header. Failed OAuth credentials, including Cloud-audience Token B, never fall back to token authentication. Missing runtime OAuth services fail closed.

Opaque token requests retain their existing validation path and continue to work through Auth0 outages. Hosted ingress must preserve its existing token authorizer, cache, and IP allowlist checks while passing OAuth candidates and discovery requests to MCP. Cookies must not rescue an invalid token, and anonymous authorizer results must not authorize the token path. OAuth discovery and challenges are enabled by configured OAuth capability, independently of runtime service availability.

#### SonarQube token requests
- Clients provide their own SonarQube token on **every request** (fully stateless)
- Token validated by SonarQube API (not the MCP server itself)
- Headers:
  - `Authorization: Bearer <token>` — **preferred**, required on every request
  - `SONARQUBE_TOKEN: <token>` — **deprecated**, still accepted for backward compatibility; will be removed in a future version
  - Deprecated server-level `SONARQUBE_ORG` fixes the Cloud organization for every request and logs a startup warning. Client organization headers and tool `organization` arguments are rejected.
  - `SONARQUBE_ORG: <org>` — optional fixed SonarQube Cloud request organization when no server organization is configured. When set, tool `organization` arguments are omitted from schemas and rejected. Otherwise, agents can use `list_organizations` and the tool argument; tools requiring an unresolved organization return discovery guidance.
  - `SONARQUBE_TOOLSETS: <comma-separated-keys>` — optional; narrows the server-level toolset for this request (cannot add toolsets beyond what the server was launched with)
  - `SONARQUBE_READ_ONLY: true|false` — optional; can further restrict to read-only for this request (cannot lift a server-level read-only restriction)

#### OAuth requests

Auth0 handles user sign-in and authorization with Proof Key for Code Exchange (PKCE). The MCP server acts as the protected resource and exchanges tokens on the user's behalf (OBO). See [Discovery and trust configuration](#discovery-and-trust-configuration) for the Sonar deployment settings. Subject identifiers are not restricted to a login provider; Auth0 organization-bound tokens remain unsupported.

1. A request without credentials receives HTTP 401 and a `WWW-Authenticate` challenge pointing to protected-resource metadata. The document identifies the exact MCP resource, trusted Auth0 issuer, and supported `mcp:tools:read` and `mcp:tools:write` scopes.
2. The client obtains an MCP access token (**Token A**) from Auth0 and sends it as `Authorization: Bearer <token>` on every MCP request.
3. `Auth0TokenVerifier` validates A's RS256 signature, issuer, MCP audience, required claims, and expiry. `Auth0OAuthAuthenticationService` requires a nonblank user subject, an originating client, and an expiry later than issuance; token duration is defined by Auth0. A must have no Cloud audience, actor chain (`act`), or organization claim (`org_id`), and must grant at least one of `mcp:tools:read` or `mcp:tools:write`. All other scope values, including `offline_access`, OIDC scopes, and Cloud scope names, are ignored when deriving delegation. A token with no recognized MCP scope receives HTTP 403 before exchange.
4. `Auth0TokenExchange` authenticates the backend application to Auth0 and requests a Cloud token using native token exchange. It sends explicit subject/requested access-token types, the Cloud audience, and exactly the Cloud scopes mapped from A's recognized MCP scopes: `mcp:tools:read` becomes `read:all`, and `mcp:tools:write` becomes `write:all`. No other Token A scope is requested in the exchange. Redirects and retries are disabled, with a 5-second connection timeout and 10-second total call timeout.
5. The server validates the returned Cloud token (**Token B**): signature and time claims, the same user, backend client, exact Cloud audience, no organization claim, and a two-level actor chain identifying the backend followed by A's originating client. B's duration is defined by Auth0, its expiry must be later than issuance, and its nonempty scope set must be contained in A's mapped Cloud delegation. Unlike Token A, any extra scope on B, including `offline_access`, invalidates the exchange.
6. `AuthenticationFilter` stores B and **B's actual scopes** in one trusted `HttpRequestAuthentication`, creates a fresh `OAuthScopeContext`, and wraps the response before dispatch. The transport extracts B and that same scope context for the request. Missing trusted authentication fails closed. A never enters the downstream Cloud API context.
7. Tool listing and execution enforce the verified grants. A permitted tool uses B and the call's selected organization to access Cloud APIs, which still enforce user permissions.

OAuth rejects the `SONARQUBE_ORG` header. Organization-aware tools use `organization` arguments, and `list_organizations` provides discovery with `mcp:tools:read`, exchanged for `read:all` on B. No organization is stored between requests. SonarQube token requests retain its optional fixed-organization header.

##### Discovery and trust configuration

These server environment variables configure Sonar's hosted Cloud deployment; they are not client settings. Supplying any supported `SONARQUBE_OAUTH_*` setting requires complete configuration. Partial or effectively blank settings fail startup. Supply credentials through deployment secret management; never commit them or place them in client configuration.

| Environment variable | Description | Default |
|----------------------|-------------|---------|
| `SONARQUBE_URL` | Explicit HTTPS SonarQube Cloud URL for the deployment. | Required for OAuth |
| `SONARQUBE_CLOUD_API_URL` | Explicit Cloud API root; must match the Cloud audience below, allowing an omitted trailing slash here. | Required for OAuth |
| `SONARQUBE_OAUTH_ISSUER` | Trusted Auth0 issuer, with path `/` and a trailing slash. | Required |
| `SONARQUBE_OAUTH_RESOURCE` | Public MCP resource and Token A audience, with path `/mcp`. | Required |
| `SONARQUBE_OAUTH_CLOUD_AUDIENCE` | Cloud API audience for Token B, with path `/` and a trailing slash. Must share the resource's scheme, host, and port. | Required |
| `SONARQUBE_OAUTH_CLIENT_ID` | Auth0 backend application's client ID for token exchange. | Required |
| `SONARQUBE_OAUTH_CLIENT_SECRET` | Auth0 backend application's client secret. Credential diagnostics are redacted. | Required |
| `SONARQUBE_OAUTH_METADATA_URL` | External HTTPS protected-resource metadata document. When set, the local metadata endpoint is not registered. | Local metadata |
| `SONARQUBE_OAUTH_CACHE_TTL_SECONDS` | Maximum exchange reuse, from `0` to `60` seconds. `0` disables reuse; token expiry can shorten it. | `60` |
| `SONARQUBE_OAUTH_CACHE_SIZE` | Maximum cached exchanges, from `1` to `5000`. | `256` |

For non-standard Cloud hostnames, also set `SONARQUBE_IS_CLOUD=true`. Do not configure a server-level `SONARQUBE_ORG`. This configuration does not enable dynamic client registration (DCR).

OAuth requires explicit HTTPS SonarQube Cloud and API URLs. The configured Cloud audience must match the API root. The MCP resource uses path `/mcp` on that same API origin; the Cloud audience and Auth0 issuer use path `/`. Trust URLs cannot contain credentials, query parameters, or fragments. Exchange client credentials are explicit and redacted from configuration diagnostics.

By default, `GET /.well-known/oauth-protected-resource/mcp` serves public metadata locally; `HEAD` is also supported. If `SONARQUBE_OAUTH_METADATA_URL` is set, 401/403 challenges advertise that external HTTPS document and no local copy is registered. The external operator must serve matching resource, issuer, and scope values. This setting does not change token audiences or the trusted issuer used for Auth0 discovery and signing keys.

##### Signing keys and bounded exchange reuse

The verifier fetches the configured issuer's JSON Web Key Set (JWKS), never a URL supplied by a token. A successful refresh replaces the complete key set for one hour. Fresh known keys bypass refresh throttling; concurrent refreshes share a result. Network refresh attempts, including failures, are limited to ten per minute, with 5-second connection/read timeouts. A failed refresh never extends snapshot validity, and expired snapshots require a successful refresh.

The exchange cache is isolated by A's authorization fingerprint, issuer, user, client, target audience, and scopes. Identical concurrent loads share one exchange, with at most 16 exchanges in flight. Failed exchanges are not cached. Entries expire at the earliest of A's expiry, B's expiry, or the configured TTL: 0–60 seconds (default 60; zero disables reuse). Cache size is 1–5000 entries (default 256). A is verified before every lookup and B before every return, including cache hits. The cache is held in memory and creates no MCP session.
