---
title: HTTP transport components and token propagation
description: The classes of the HTTP transport and how each request carries its own credentials.
---

# HTTP transport components and token propagation

## Architecture Components

### 1. Transport Layer

```
┌─────────────────────────────────────────────────────┐
│                  MCP Client                         │
│            (Cursor, VS Code, etc.)                  │
└────────────────┬────────────────────────────────────┘
                 │ HTTP POST    (MCP requests)
                 │ HTTP GET     (optional SSE stream attempt per Streamable HTTP spec)
                 │ HTTP OPTIONS (CORS preflight)
                 │ Headers: Authorization: Bearer <token> (required, preferred)
                 │          SONARQUBE_TOKEN (deprecated, token requests)
                 │          SONARQUBE_ORG (optional, Cloud token requests)
                 │          SONARQUBE_TOOLSETS (optional, per-request override)
                 │          SONARQUBE_READ_ONLY (optional, per-request override)
                 ▼
┌─────────────────────────────────────────────────────┐
│              Jetty HTTP Server                      │
│                (Port XXXX)                          │
└────────────────┬────────────────────────────────────┘
                 │
                 ▼
┌─────────────────────────────────────────────────────┐
│            Servlet Filter Chain                     │
│  1. McpSecurityFilter (CORS + Origin validation)    │
│  2. AuthenticationFilter (token validation)         │
└────────────────┬────────────────────────────────────┘
                 │
                 ▼
┌─────────────────────────────────────────────────────┐
│     HttpServletStatelessServerTransport             │
│   (MCP SDK - stateless, extracts McpTransportCtx)   │
└────────────────┬────────────────────────────────────┘
                 │
                 ▼
┌─────────────────────────────────────────────────────┐
│       PerRequestToolFilteringHandler                │
│  (list schema adjustment and call authorization)    │
└────────────────┬────────────────────────────────────┘
                 │
                 ▼
┌─────────────────────────────────────────────────────┐
│            MCP Tool Execution                       │
│  (reads token + toolset filters from                │
│   McpTransportContext ThreadLocal)                  │
└─────────────────────────────────────────────────────┘
```

### 2. Key Classes

#### `HttpServerTransportProvider`
- **Location**: `org.sonarsource.sonarqube.mcp.transport.HttpServerTransportProvider`
- **Purpose**: Bootstraps Jetty and extracts a fresh `McpTransportContext` per request. Every request requires the authentication filter's trusted result. Token requests use the selected token and optional organization header; OAuth requests use only the exchanged Cloud token and fresh scope context. The transport never reselects credentials from raw headers. Both paths retain request tool preferences.

#### `AuthenticationFilter`
- **Location**: `org.sonarsource.sonarqube.mcp.authentication.AuthenticationFilter`
- **Purpose**: Selects token authentication or authenticates OAuth requests through `Auth0OAuthAuthenticationService`. OAuth accepts a single `Authorization: Bearer` header and never falls back to the deprecated token header. Runs **after** `McpSecurityFilter`, which handles CORS preflight and Origin validation. Local OAuth metadata is public only when configured for local serving; MCP requests remain subject to authentication.

#### `McpSecurityFilter`
- **Location**: `org.sonarsource.sonarqube.mcp.transport.McpSecurityFilter`
- **Purpose**: Security and CORS handling (Origin validation, CORS headers)

#### `PerRequestToolFilteringHandler`
- **Location**: `org.sonarsource.sonarqube.mcp.transport.PerRequestToolFilteringHandler`
- **Purpose**: Supplies the SDK discovery filter for request tool preferences and verified OAuth scopes. Adjusts organization schemas in list responses and enforces direct-call authorization. Insufficient-scope calls mark a request-local `OAuthScopeContext`; `OAuthScopeResponseWrapper` converts the SDK response into an HTTP 403 challenge without dispatching the tool.

#### `SonarQubeMcpServer` (ServerApiProvider)
- **Location**: `org.sonarsource.sonarqube.mcp.SonarQubeMcpServer`
- **Purpose**: In HTTP stateless mode, wraps tool execution with its own `ThreadLocal<McpTransportContext>`, cleaned up in `finally`. `ServerApiProvider.get()` reads it to create a per-request `ServerApi` instance.

## Token Propagation

### Design: Stateless Per-Request Token Extraction

The transport uses `HttpServletStatelessServerTransport` from the MCP Java SDK. For every incoming POST request, a `contextExtractor` function populates a fresh `McpTransportContext`. Both paths extract the downstream credential from the single trusted authentication result. OAuth requests additionally carry their fresh scope context. Missing or inconsistent trusted results fail closed without reading raw credentials.

The SDK passes the context to the tool handler. `SonarQubeMcpServer.toStatelessSpec()` sets the server's own `ThreadLocal<McpTransportContext>` for tool execution and removes it in `finally`, so `ServerApiProvider.get()` can access the token and org without any session lookup:

```
1. HTTP Request arrives
   └─> AuthenticationFilter selects the credential and stores its trusted result
   └─> contextExtractor reads that result and request preferences
       plus SONARQUBE_ORG for token requests
   └─> SDK receives the request-specific McpTransportContext

2. PerRequestToolFilteringHandler
   └─> Reads request preferences and, for OAuth requests, verified scopes
   └─> Adjusts organization schemas after SDK discovery and authorizes tools/call before dispatch

3. SonarQubeMcpServer tool wrapper (tools/call)
   └─> Sets its ThreadLocal for tool execution and cleans it up in finally
   └─> ServerApiProvider.get() reads McpTransportContext from that ThreadLocal
   └─> Token requests extract the effective org: configured SONARQUBE_ORG is fixed (request header rejected);
       otherwise the optional header fixes the request organization
   └─> Creates a fresh ServerApi for this request
```

### Why This Design?

1. **Stateless**: No session-to-token mapping; each request is self-contained
2. **Horizontally scalable**: No sticky sessions required — any server instance can handle any request
3. **Simple**: No `ConcurrentHashMap` for session management, no session hijacking surface
4. **Per-request isolation**: A new `ServerApi` is created for each request using only the credentials from that request

## Organization selection

Organization-aware tool calls capture one immutable `ServerApi`. For token requests, a configured server organization or optional organization header fixes the organization and rejects tool arguments; without either, tools select the organization through their argument. Nested requests reuse the selected API. Discovery is organization-free, and per-call selections are never persisted between requests. Analytics captures the selected API on the request thread before asynchronous dispatch. OAuth always selects organizations through tool arguments.
