---
title: HTTP per-request tool filtering
description: How request headers and OAuth scopes narrow the tools a caller can list and call.
---

# HTTP per-request tool filtering

## Per-Request Tool Filtering

In HTTP(S) mode, clients can **narrow** the set of visible tools on a per-request basis by sending optional HTTP headers. These headers apply additional filtering on top of the server-level `SONARQUBE_TOOLSETS` and `SONARQUBE_READ_ONLY` environment variables — they can only reduce the scope, never expand it:

- If the server was launched with `SONARQUBE_READ_ONLY=true`, write tools are absent from the server's tool set and cannot be re-enabled per-request.
- If the server was launched with a restricted `SONARQUBE_TOOLSETS`, per-request headers can select a subset of those toolsets, but cannot add toolsets beyond what the server was launched with.

### Headers

| Header | Description |
|--------|-------------|
| `SONARQUBE_TOOLSETS` | Comma-separated list of toolset keys to enable for this request (e.g., `issues,quality-gates`). Must be a subset of the server-level `SONARQUBE_TOOLSETS`; toolsets not enabled at server startup are silently ignored. The `projects` toolset is always included regardless of this header. |
| `SONARQUBE_READ_ONLY` | Set to `true` to restrict this request to read-only tools only. Has no effect if the server was already launched with `SONARQUBE_READ_ONLY=true` (write tools are already absent). |

### Filtering

The HTTP server registers an SDK `addToolFilter` that evaluates discovery visibility from each request's `McpTransportContext`. `PerRequestToolFilteringHandler` adjusts organization-specific schemas in the SDK list response and enforces the same restrictions on direct `tools/call` requests. The SDK filter controls discovery only; direct-call authorization remains required. Checks run in this order: tool existence and ordinary category/read-only restrictions, OAuth scopes, per-tool enablement, then dispatch. Unknown or ordinarily filtered tools retain their existing errors.

Requests other than `tools/list` and `tools/call` are delegated to the SDK. Unsupported methods return JSON-RPC `-32601` (`Method not found`). An unexpected discovery-filter exception fails the entire listing with an opaque `-32603` (`Internal error`); no partial tool list or exception details are returned. Explicit MCP errors from filters retain their code and message. These SDK errors are carried by HTTP 200 and do not trigger an OAuth scope challenge.

OAuth scopes are independent of the `SONARQUBE_READ_ONLY` preference and are not client-supplied headers or published tool-schema fields. Tool requirements use Token B's Cloud scope names internally:

- Read-only tools require `read:all`.
- Other tools default to `write:all`.
- A tool can explicitly require both scopes when its operations need both.

`write:all` does not grant read access, and `read:all` does not grant write access. B may contain fewer scopes than requested by A's mapped delegation; only B's grants govern tool access. An inventory test pins the hosted tool set and its scope requirements. Stdio-only Vortex tools are not exposed through hosted HTTP.

An otherwise eligible call lacking scopes executes no tool or entitlement check. It returns a JSON-RPC error with actual HTTP **403**, `Cache-Control: no-store`, and a `WWW-Authenticate` challenge containing `error="insufficient_scope"`, the metadata URL, and that tool's required scopes translated back to `mcp:tools:read` / `mcp:tools:write` for the client. The request-local response wrapper preserves this status despite the stateless SDK's normal HTTP 200 response handling; denial state is never stored in the token cache or shared between requests.

### Security Notes

- The `SONARQUBE_TOOLSETS` and `SONARQUBE_READ_ONLY` headers are **not** authentication headers. They are read by the SDK's `contextExtractor` inside the servlet — which only runs after both `McpSecurityFilter` and `AuthenticationFilter` have passed the request through. An unauthenticated request is rejected with HTTP 401 by `AuthenticationFilter` before the `contextExtractor` (and thus any filtering logic) runs.
- The raw header values are **never** echoed back in responses or error messages. Invalid toolset keys are silently discarded by `ToolCategory.parseCategories()`, preventing any header injection via error payloads.

### Example Client Configuration

When no server organization is configured, this token-authentication example fixes the request organization. Omit the header to select organizations through tool arguments. OAuth always uses tool arguments and rejects this header.

```json
{
  "mcpServers": {
    "sonarqube-https": {
      "url": "https://your-server:8443/mcp",
      "headers": {
        "Authorization": "Bearer <your-token>",
        "SONARQUBE_ORG": "<your-org>",
        "SONARQUBE_TOOLSETS": "issues,quality-gates",
        "SONARQUBE_READ_ONLY": "true"
      }
    }
  }
}
```
