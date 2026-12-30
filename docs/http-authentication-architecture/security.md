---
title: HTTP transport security considerations
description: DNS rebinding protection, token handling and what to validate before production.
---

# HTTP transport security considerations

## Security Considerations

### DNS Rebinding Protection

**Threat**: Attacker could use DNS rebinding to access a local MCP server from a remote website.

**Mitigation**: `McpSecurityFilter` validates the `Origin` header as a browser-layer backstop on local bindings. Bearer authentication remains the primary control.

**Origin enforcement** (returns 403 when triggered):
- Applies only on local bindings (`127.0.0.1`, `localhost`, `0.0.0.0`).
- Skipped when the request carries `Authorization: Bearer …` or the legacy `SONARQUBE_TOKEN` header (native MCP clients).
- Skipped on OAuth bootstrap paths without a token: `POST /mcp` (401 discovery) and `GET /.well-known/*` (Protected Resource Metadata).
- Not applied on remote host bindings (e.g. SonarQube Cloud hosted); use `SONARQUBE_HTTP_ALLOWED_ORIGINS` for browser CORS only.

**Allowed Origins** (for CORS response headers and local enforcement):
- When bound to `127.0.0.1` or `localhost` (default): localhost browser origins (`http://localhost`, `http://127.0.0.1`, `http://[::1]`, with any port).
- When bound to `0.0.0.0` (required for container port mapping): same CORS policy as localhost bindings.
- Additional origins can be whitelisted via `SONARQUBE_HTTP_ALLOWED_ORIGINS` (comma-separated full origin URLs, e.g. `https://sonarcloud.io, https://my-app.example.com`).

> ⚠️ **Important**: The server defaults to binding to `127.0.0.1` (localhost) for security. This is the recommended configuration for local development. `SONARQUBE_HTTP_HOST=0.0.0.0` is for container listen address only. Use `SONARQUBE_HTTP_ALLOWED_ORIGINS` to extend the origin allowlist when deploying behind a web application.

### Token Security

**Server-side**:
- Credentials and token values are redacted from diagnostics; authentication errors do not expose Auth0 responses or verifier internals.
- SonarQube tokens are validated by SonarQube APIs. OAuth verifies A and B locally before using B downstream.
- OAuth cache entries contain only validated downstream credentials and are bounded by token expiry, TTL, and capacity. Neither token is written to persistent storage.

**Transport**:
- The public OAuth resource must use HTTPS, directly or through a trusted TLS-terminating proxy.
- Bearer tokens belong in HTTP headers, never URL query parameters.

**Storage**:
- Clients remain responsible for secure token storage.
- Backend exchange credentials must come from deployment secret management.

### Production Readiness

The automated tests use controlled signing keys and simulated Auth0/Cloud responses. Before production rollout, validate live Auth0 application/API configuration, native OBO behavior and actor claims, Cloud scope enforcement and user permissions, regional audiences, signing-key rotation, reverse-proxy routing and challenge headers, and OAuth discovery/consent/step-up with supported MCP clients. Live Auth0/SQC validation is a deployment requirement; it is not established by the repository tests.
