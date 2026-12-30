---
title: Tool loading and analyzer synchronization
description: How tools load at startup while analyzers synchronize in the background.
---

# Tool Loading and Analyzer Synchronization

## The Problem

The SonarQube MCP Server needs to perform several initialization steps:
- Check SonarQube server version compatibility
- Initialize the SonarLint backend
- Download and synchronize analyzer plugins (can take a minute)
- Load and register all tools

Downloading analyzers is slow and shouldn't block tool availability.

## The Solution

The server initializes the backend immediately with empty analyzers, loads all tools synchronously, then downloads analyzers in the background and restarts the backend with them.

**Phase 1: Immediate Startup (synchronous)**
- Initialize backend with empty analyzers
- Check IDE bridge availability (requires backend)
- Load and register ALL tools
- Start MCP server with full tool list

**Phase 2: Analyzer Download (background)**
- Download and synchronize analyzer plugins
- Restart backend with downloaded analyzers
- Code analysis tools become fully functional

This approach makes all tools available immediately. The slow analyzer download happens in the background without blocking users.

## Registration responsibilities

- Each `Tool` declares a `ToolAvailability`: categories, supported transports, and a predicate over startup capabilities. The predicate performs no network calls.
- `ToolCategory` declares default selection per transport. Categories without default transports are opt-in; `projects` is always enabled. Agentic readiness is selected by default on stdio and requires explicit opt-in on HTTP. Explicit toolset selection replaces defaults, and a tool is selected when any of its categories matches.
- `ToolCapabilitiesResolver` resolves deployment, version, entitlement, feature-flag, and IDE availability decisions once during startup. It returns the immutable `ToolCapabilities` snapshot together with the available bridge client. The snapshot distinguishes local, IDE, Vortex, and unavailable analysis; the resolver retains no mutable result state.
- `ToolCatalog` constructs and selects tools in its constructor. It defers construction when required dependencies may be absent, checking availability before invoking the factory. It also checks availability for the discovered proxy tools supplied by the server. Its supported and enabled lists are read-only. Architecture read and write tools share the same read limiter.
- `SonarQubeMcpServer` owns service and proxy lifecycle, resolves capabilities, constructs the catalog, and wires enabled tools into the MCP transport. It composes base, feature, and proxy instructions; feature workflow text lives beside the feature. Background analyzer downloads depend on the catalog's enabled tools.

The catalog retains two views: **supported tools**, admitted by transport and capability, and **enabled tools**, narrowed by startup category/read-only configuration. Opt-in behavior comes from per-transport category defaults rather than capability checks. HTTP requests can only narrow enabled tools further; OAuth scopes and execution-time checks remain request-specific.

Vortex proxy discovery and advanced analysis have different requirements. Cloud advanced analysis also requires a workspace and can use an entitled accessible organization when no single organization is selected; proxy discovery needs a selected entitled organization. On Server, entitlement without a workspace keeps both advanced and local analysis absent. Forced-local analysis applies only on Cloud. HTTP local analysis still requires a startup token.

## Architecture Flow

```
Server Startup
    │
    ├─ Create basic services
    ├─ Check SonarQube version
    │
    ▼
┌──────────────────────────────────────┐
│ Phase 1: Immediate Initialization    │
│                                      │
│ ✅ Initialize backend (no analyzers) │
│ ✅ Check IDE bridge availability     │
│ ✅ Load ALL tools                    │
│                                      │
│ → Full tool list available           │
│ → Users can start working!           │
└──────────────────────────────────────┘
    │
    ▼
Start MCP Server (all tools registered)
    │
    ▼
Background Thread Starts
    │
    ├─ Synchronize analyzer plugins
    ├─ Download missing analyzers
    │
    ▼
┌──────────────────────────────────────┐
│ Phase 2: Backend Restart             │
│                                      │
│ ✅ Shutdown current backend          │
│ ✅ Restart with new analyzers        │
│                                      │
│ → Code analysis fully functional     │
└──────────────────────────────────────┘
    │
    ▼
Initialization Complete
```

## Tool Availability

All tools are registered at startup:

**REST API Tools** - Work immediately
- Project search, issue management, quality gates
- System health, metrics, rules
- No analyzer dependency

**Analysis Tools** - Available immediately, fully functional after Phase 2
- `analyze_code_snippet` - Analyzes code using SonarLint backend. **Deprecated** in favor of `analyze_file_list` and Vortex toolset, will be removed in a future release
- `analyze_file_list` - Uses IDE bridge (if available); also tagged under the `ide` toolset alongside `analysis`
- Analysis works once analyzers are downloaded

Cloud stdio registers either Vortex analysis (when the workspace is mounted and at least one accessible organization is entitled) or local analysis, preserving an explicitly configured IDE bridge. `SONARQUBE_FORCE_LOCAL_ANALYSIS=true` selects snippet analysis even for entitled organizations in Cloud stdio only. Confirmed entitlements are cached for the session; the advanced tool still validates the selected organization.

Cloud and Server HTTP/HTTPS register `analyze_code_snippet` and download analyzers when a startup `SONARQUBE_TOKEN` is provided and the `analysis` toolset is enabled. The startup token is required for analyzer initialization; Cloud plugin downloads remain anonymous, while Server downloads use the startup token. Analysis calls retrieve quality profiles and active rules with the caller’s credentials and, on Cloud, the organization selected for the request. No Vortex entitlement is required. Without a startup token or with the `analysis` toolset disabled, snippet analysis and analyzer downloads are unavailable. `SONARQUBE_FORCE_LOCAL_ANALYSIS` cannot bypass the startup token requirement.

## Backend Restart

The `BackendService.restartWithAnalyzers()` method handles the transition:

1. If backend not initialized → Initialize with analyzers directly
2. If backend already running:
   - Shut down current backend gracefully
   - Close launcher
   - Reset state
   - Initialize new backend with analyzers

Error handling ensures restart proceeds even if shutdown fails.

## Error Handling

The architecture provides graceful degradation:

- **Backend initialization fails:** Server continues, analysis tools unavailable
- **Analyzer download fails:** Tools work, but analysis has limited language support
- **Backend restart fails:** Logs warning, continues with previous state

## Testing

The test harness calls `server.waitForInitialization()` to ensure both phases complete before tests run. This guarantees tests see the backend fully initialized with analyzers.

## Benefits

- **Instant tool availability:** All tools registered at startup
- **No blocking:** Analyzer download happens in background
- **Better UX:** Users can browse projects, issues, rules immediately
- **Fault tolerance:** Analyzer failures don't break REST API tools
- **IDE bridge check at startup:** Proper tool selection from the start

---

**Related Files:**
- `src/main/java/org/sonarsource/sonarqube/mcp/SonarQubeMcpServer.java` - Service lifecycle and MCP wiring
- `src/main/java/org/sonarsource/sonarqube/mcp/tools/ToolCatalog.java` - Tool construction and selection
- `src/main/java/org/sonarsource/sonarqube/mcp/tools/ToolCapabilitiesResolver.java` - Shared startup capability checks
- `src/main/java/org/sonarsource/sonarqube/mcp/slcore/BackendService.java` - Backend restart logic
- `src/main/java/org/sonarsource/sonarqube/mcp/tools/ToolExecutor.java` - Waits for initialization
- `src/test/java/org/sonarsource/sonarqube/mcp/harness/SonarQubeMcpServerTestHarness.java` - Test synchronization
