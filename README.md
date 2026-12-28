<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://assets-eu-01.kc-usercontent.com/ef593040-b591-0198-9506-ed88b30bc023/a23fc7ba-23f0-489a-829d-ed88c0748521/Sonar_Logo_Dark%20Backgrounds.svg">
    <img src="https://assets-eu-01.kc-usercontent.com/ef593040-b591-0198-9506-ed88b30bc023/82c13eba-d95c-4bb8-8007-7ce77c14e043/Sonar_Logo_Light%20Backgrounds.svg" alt="Sonar logo" width="400">
  </picture>
</p>

[![Build](https://github.com/SonarSource/sonarqube-mcp-server/actions/workflows/build.yml/badge.svg?branch=master)](https://github.com/SonarSource/sonarqube-mcp-server/actions/workflows/build.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=SonarSource_sonarqube-mcp-server&metric=alert_status&token=364a508a1e77096460f8571d8e66b41c99c95bea)](https://sonarcloud.io/summary/new_code?id=SonarSource_sonarqube-mcp-server)

<!-- sonar-marketing:start -->
<!-- Marketing maintains this section. For wording changes, consult the relevant Product Marketing Manager (PMM). Repository CODEOWNERS review accuracy and merge changes. -->

# SonarQube MCP Server

The SonarQube MCP Server is a Model Context Protocol (MCP) server that enables seamless integration with SonarQube Server or Cloud for code quality and security.
It also supports the analysis of code snippet directly within the agent context.

Start with the [quick setup](#quick-setup), or learn more about the [SonarQube product family](https://www.sonarsource.com/products/sonarqube/).

<!-- sonar-marketing:end -->

[Documentation](https://docs.sonarsource.com/sonarqube-mcp-server/) · [Configuration Generator](https://mcp.sonarqube.com/config-generator.html) · [Tools Reference](https://docs.sonarsource.com/sonarqube-mcp-server/reference/tools) · [Troubleshooting](https://docs.sonarsource.com/sonarqube-mcp-server/resources/troubleshooting)

## What you can do

Once connected, ask your AI agent questions like:

- *"My quality gate is failing on this branch — explain why and help me fix the blocking issues."*
- *"Check PR #247 in `web-app` for open issues, security findings, and dependency risks before I merge."*
- *"Find the files with the lowest test coverage in my project and show the uncovered lines."*
- *"Analyze `src/auth/AuthController.java` for security and code quality issues before I commit."*

See more workflows in [Prompt examples](https://docs.sonarsource.com/sonarqube-mcp-server/setup/prompt-examples).

## Choose your setup

| Mode | Target | Transport & auth | Tools available | Best for |
|------|--------|------------------|-----------------|----------|
| **Hosted SonarQube Cloud** | SonarQube Cloud (EU, US, AU) | Streamable HTTP (`/mcp`), OAuth (`mcp:tools:read` / `mcp:tools:write`) or user token | Fixed REST toolset (no local analysis, Vortex, or IDE bridge) | Zero local setup and fast onboarding |
| **Self-hosted local** *(default)* | SonarQube Cloud & Server (≥ 2025.1 SQS / ≥ 25.1 SQCB) | Stdio via Docker (or JAR), `SONARQUBE_TOKEN` env var | Full toolset, including workspace mount, Sonar Vortex, and SonarQube for IDE bridge | Local development and code analysis |
| **Self-hosted remote** | SonarQube Cloud & Server (≥ 2025.1 SQS / ≥ 25.1 SQCB) | Streamable HTTP / HTTPS (`/mcp`), per-request `Authorization: Bearer <token>` | REST tools (+ `analyze_code_snippet` if started with a token) | Shared multi-user deployments |

Running **SonarQube Server 2026.3 or later**? Administrators can also install the embedded [SonarQube Server-hosted MCP server](https://docs.sonarsource.com/sonarqube-mcp-server/setup/sonarqube-server-hosted) (with OAuth support on SonarQube Server 2026.6+).

## Quick setup

The fastest way to generate a ready-to-use configuration for your IDE or CLI is the **[SonarQube MCP Server Configuration Generator](https://mcp.sonarqube.com/config-generator.html)**.

**One-click install (Docker stdio):**

- **Cursor:**
  - SonarQube Cloud: [![Install for SonarQube Cloud](https://cursor.com/deeplink/mcp-install-dark.svg)](https://cursor.com/en-US/install-mcp?name=sonarqube&config=eyJlbnYiOnsiU09OQVJRVUJFX1RPS0VOIjoiWU9VUl9UT0tFTiIsIlNPTkFSUVVCRV9PUkciOiJZT1VSX1NPTkFSUVVCRV9PUkcifSwiY29tbWFuZCI6ImRvY2tlciBydW4gLS1pbml0IC0tcHVsbD1hbHdheXMgLWkgLS1ybSAtZSBTT05BUlFVQkVfVE9LRU4gLWUgU09OQVJRVUJFX09SRyBzb25hcnNvdXJjZS9zb25hcnF1YmUtbWNwIn0%3D)
  - SonarQube Server: [![Install for SonarQube Server](https://cursor.com/deeplink/mcp-install-dark.svg)](https://cursor.com/en-US/install-mcp?name=sonarqube&config=eyJlbnYiOnsiU09OQVJRVUJFX1RPS0VOIjoiWU9VUl9VU0VSX1RPS0VOIiwiU09OQVJRVUJFX1VSTCI6IllPVVJfU09OQVJRVUJFX1VSTCJ9LCJjb21tYW5kIjoiZG9ja2VyIHJ1biAtLWluaXQgLS1wdWxsPWFsd2F5cyAtaSAtLXJtIC1lIFNPTkFSUVVCRV9UT0tFTiAtZSBTT05BUlFVQkVfVVJMIHNvbmFyc291cmNlL3NvbmFycXViZS1tY3AifQ%3D%3D)
- **VS Code:** [![Install for SonarQube Cloud](https://img.shields.io/badge/VS_Code-Install_for_SonarQube_Cloud-0098FF?style=flat-square&logo=visualstudiocode&logoColor=white)](https://insiders.vscode.dev/redirect/mcp/install?name=sonarqube&inputs=%5B%7B%22id%22%3A%22SONARQUBE_TOKEN%22%2C%22type%22%3A%22promptString%22%2C%22description%22%3A%22SonarQube%20Cloud%20Token%22%2C%22password%22%3Atrue%7D%2C%7B%22id%22%3A%22SONARQUBE_ORG%22%2C%22type%22%3A%22promptString%22%2C%22description%22%3A%22SonarQube%20Cloud%20Organization%20Key%22%2C%22password%22%3Afalse%7D%5D&config=%7B%22command%22%3A%22docker%22%2C%22args%22%3A%5B%22run%22%2C%22--init%22%2C%22--pull%3Dalways%22%2C%22-i%22%2C%22--rm%22%2C%22-e%22%2C%22SONARQUBE_TOKEN%22%2C%22-e%22%2C%22SONARQUBE_ORG%22%2C%22sonarsource%2Fsonarqube-mcp%22%5D%2C%22env%22%3A%7B%22SONARQUBE_TOKEN%22%3A%22%24%7Binput%3ASONARQUBE_TOKEN%7D%22%2C%22SONARQUBE_ORG%22%3A%22%24%7Binput%3ASONARQUBE_ORG%7D%22%7D%7D) [![Install for SonarQube Server](https://img.shields.io/badge/VS_Code-Install_for_SonarQube_Server-0098FF?style=flat-square&logo=visualstudiocode&logoColor=white)](https://insiders.vscode.dev/redirect/mcp/install?name=sonarqube&inputs=%5B%7B%22id%22%3A%22SONARQUBE_TOKEN%22%2C%22type%22%3A%22promptString%22%2C%22description%22%3A%22SonarQube%20Server%20User%20Token%22%2C%22password%22%3Atrue%7D%2C%7B%22id%22%3A%22SONARQUBE_URL%22%2C%22type%22%3A%22promptString%22%2C%22description%22%3A%22SonarQube%20Server%20URL%22%2C%22password%22%3Afalse%7D%5D&config=%7B%22command%22%3A%22docker%22%2C%22args%22%3A%5B%22run%22%2C%22--init%22%2C%22--pull%3Dalways%22%2C%22-i%22%2C%22--rm%22%2C%22-e%22%2C%22SONARQUBE_TOKEN%22%2C%22-e%22%2C%22SONARQUBE_URL%22%2C%22sonarsource%2Fsonarqube-mcp%22%5D%2C%22env%22%3A%7B%22SONARQUBE_TOKEN%22%3A%22%24%7Binput%3ASONARQUBE_TOKEN%7D%22%2C%22SONARQUBE_URL%22%3A%22%24%7Binput%3ASONARQUBE_URL%7D%22%7D%7D)

### Local Docker (Stdio)

**SonarQube Cloud:**

```json
{
  "mcpServers": {
    "sonarqube": {
      "command": "docker",
      "args": [
        "run", "--init", "--pull=always", "-i", "--rm",
        "-e", "SONARQUBE_TOKEN",
        "-e", "SONARQUBE_ORG",
        "sonarsource/sonarqube-mcp"
      ],
      "env": {
        "SONARQUBE_TOKEN": "<YOUR_TOKEN>",
        "SONARQUBE_ORG": "<YOUR_ORG>"
      }
    }
  }
}
```

**SonarQube Server:**

```json
{
  "mcpServers": {
    "sonarqube": {
      "command": "docker",
      "args": [
        "run", "--init", "--pull=always", "-i", "--rm",
        "-e", "SONARQUBE_TOKEN",
        "-e", "SONARQUBE_URL",
        "sonarsource/sonarqube-mcp"
      ],
      "env": {
        "SONARQUBE_TOKEN": "<YOUR_USER_TOKEN>",
        "SONARQUBE_URL": "<YOUR_SERVER_URL>"
      }
    }
  }
}
```

- **SonarQube Cloud regions & orgs:** A token without `SONARQUBE_URL` defaults to SonarQube Cloud EU (`https://sonarcloud.io`). For Cloud US or AU, add `"-e", "SONARQUBE_URL"` to `args` before `"sonarsource/sonarqube-mcp"` and set `"SONARQUBE_URL"` in `env` to `https://sonarqube.us` (US) or `https://sonarqube.au` (AU). `SONARQUBE_ORG` is optional — omit it to auto-detect a single accessible org or let the agent discover orgs via `list_organizations` and pass `organization` per tool call.
- **SonarQube Server requirements:** Use a **USER** [token](https://docs.sonarsource.com/sonarqube-server/latest/user-guide/managing-tokens/#generating-a-token) (project and global tokens are not supported). Requires SonarQube Server **2025.1+** or SonarQube Community Build **25.1+**.
- **Container runtime & pinning:** Any OCI runtime (Podman, nerdctl) works in place of `docker`. Pin to a version tag from [Docker Hub](https://hub.docker.com/r/sonarsource/sonarqube-mcp/tags) (e.g., `sonarsource/sonarqube-mcp:1.35.0.6306` or a Server-aligned tag like `2026.5.0`) and remove `--pull=always` for reproducible setups.
- **Token security:** Never commit tokens to version control or hardcode them in shell history. Prefer environment variable forwarding (`export SONARQUBE_TOKEN=...` with `-e SONARQUBE_TOKEN`) or your client's secret prompts.

### Hosted SonarQube Cloud (Remote HTTP)

For OAuth-capable MCP clients, point directly at the hosted endpoint and sign in when prompted (no token header required):

```json
{
  "mcpServers": {
    "sonarqube": {
      "type": "http",
      "url": "https://api.sonarcloud.io/mcp"
    }
  }
}
```

Use `https://api.sonarqube.us/mcp` for Cloud US or `https://api.sonarqube.au/mcp` for Cloud AU. OAuth grants `mcp:tools:read` and `mcp:tools:write` independently and selects organizations via `list_organizations` and tool `organization` arguments (`SONARQUBE_ORG` headers are rejected for OAuth). Existing user-token clients (`Authorization: Bearer <token>`) remain supported. See [SonarQube Cloud-hosted](https://docs.sonarsource.com/sonarqube-mcp-server/setup/sonarqube-cloud-hosted) for supported OAuth clients and token header options.

### Client-specific guides

Step-by-step instructions for **Antigravity**, **Claude Code**, **Codex CLI**, **Cursor**, **GitHub Copilot CLI**, **GitHub Copilot Coding Agent**, **Kiro**, **VS Code**, **Windsurf**, and **Zed** are maintained in the [IDE/CLI quickstart guides](https://docs.sonarsource.com/sonarqube-mcp-server/setup/quickstart-guides).

## Configuration

### Core environment variables

| Variable | Default | Description |
|----------|---------|-------------|
| `SONARQUBE_TOKEN` | — | SonarQube [Cloud](https://docs.sonarsource.com/sonarqube-cloud/managing-your-account/managing-tokens/) or [Server **USER**](https://docs.sonarsource.com/sonarqube-server/latest/user-guide/managing-tokens/#generating-a-token) token. Required in stdio; optional startup token in HTTP/HTTPS (enables `analyze_code_snippet`). |
| `SONARQUBE_URL` | `https://sonarcloud.io` | SonarQube Server URL, or Cloud region URL (`https://sonarqube.us` for US, `https://sonarqube.au` for AU). |
| `SONARQUBE_ORG` | — | Optional Cloud organization [key](https://sonarcloud.io/account/organizations). In stdio, fixes the org and removes `organization` from schemas. Deprecated as a server env var in HTTP/HTTPS (use the request header or tool argument instead; rejected with OAuth). |
| `SONARQUBE_PROJECT_KEY` | — | Optional default project key. Removes required `projectKey` parameters from tool schemas. |
| `SONARQUBE_TOOLSETS` | 13 stdio / 12 HTTP | Comma-separated toolset keys to enable (see [Toolsets and tools](#toolsets-and-tools)). `projects` is always enabled. |
| `SONARQUBE_READ_ONLY` | `false` | Set to `true` to disable all write tools (cumulative with `SONARQUBE_TOOLSETS`). |
| `SONARQUBE_IDE_PORT` | — | Port (`64120`–`64130`) for local SonarQube for IDE integration (stdio only). |
| `SONARQUBE_FORCE_LOCAL_ANALYSIS` | `false` | On Cloud stdio, forces `analyze_code_snippet` instead of Vortex or IDE bridge (requires the `analysis` toolset). Has no effect on Server or HTTP/HTTPS. |
| `SONARQUBE_DEBUG_ENABLED` | `false` | Enables debug logging to both the log file and `STDERR`. |
| `SONARQUBE_LOG_TO_FILE_DISABLED` | `false` | Disables writing logs to `STORAGE_PATH/logs/mcp.log`. |
| `STORAGE_PATH` | `/app/storage` *(container)* | Mandatory writable directory for analyzers and logs. Preconfigured in the Docker image; required when running the JAR. |
| `TELEMETRY_DISABLED` | `false` | Set to `true` to disable anonymous usage telemetry. |

See the complete [Environment variables reference](https://docs.sonarsource.com/sonarqube-mcp-server/reference/environment-variables) for HTTP/HTTPS, TLS, and Vortex options.

### Workspace mount, analysis, and IDE integration

Mount your repository root at `/app/mcp-workspace` (so `.git` is inside the mount) to let analysis tools read files directly via project-relative `filePath` instead of passing full file contents through the agent's context window. The mount is also forwarded to the Vortex engine as `SONAR_WORKSPACE_DIR` unless explicitly overridden:

```bash
docker run --init --pull=always -i --rm \
  -e SONARQUBE_TOKEN -e SONARQUBE_ORG \
  -v /path/to/your/project:/app/mcp-workspace \
  sonarsource/sonarqube-mcp
```

In stdio mode, analysis tools are selected at startup:

- **Sonar Vortex (`run_advanced_code_analysis` and Vortex context):** Requires a Vortex-relevant toolset (`vortex`, or deprecated `cag`/`analysis`) and combined Vortex entitlement. **Vortex context** tools load only for an entitled Server instance or a single resolved Cloud startup organization (set via `SONARQUBE_ORG` or uniquely auto-detected — skipped when multiple Cloud orgs are accessible without `SONARQUBE_ORG`). **Vortex analysis** (`run_advanced_code_analysis`) requires `/app/mcp-workspace`; on Cloud it registers when at least one accessible org is entitled (validating per call), and on an entitled Server without a mount no local analysis fallback is registered.
- **SonarQube for IDE bridge (`analyze_file_list`, `toggle_automatic_analysis`):** Used when Vortex analysis is inactive and `SONARQUBE_IDE_PORT` reaches a running [SonarQube for IDE](https://www.sonarsource.com/products/sonarlint/) instance. On Linux containers, add `--network=host` so the container can reach localhost. See [Integrate with SonarQube for IDE](https://docs.sonarsource.com/sonarqube-mcp-server/setup/integrate-with-sonarqube-for-ide).
- **Local snippet fallback (`analyze_code_snippet`, deprecated):** Used when neither Vortex nor the IDE bridge is active, or when `SONARQUBE_FORCE_LOCAL_ANALYSIS=true` is set on Cloud stdio with the `analysis` toolset enabled (which bypasses the IDE bridge). Over HTTP/HTTPS, both Cloud and Server expose `analyze_code_snippet` only when started with a `SONARQUBE_TOKEN` and the `analysis` toolset enabled.

### Self-hosted Streamable HTTP/HTTPS and enterprise networking

For shared multi-user deployments, enable **Streamable HTTP** with `SONARQUBE_TRANSPORT=https` (recommended for production; `http` is for trusted non-production use only, and legacy SSE-only transport is not supported). When running in a container, bind `SONARQUBE_HTTP_HOST=0.0.0.0` (defaults to `127.0.0.1`, port `SONARQUBE_HTTP_PORT`, default `8080`).

- **Stateless per-request auth & filtering:** Clients connect to `/mcp` with `Authorization: Bearer <token>` (the legacy `SONARQUBE_TOKEN` header is deprecated). Optional per-request headers (`SONARQUBE_ORG` for Cloud token auth, `SONARQUBE_TOOLSETS`, `SONARQUBE_READ_ONLY`) can further narrow scope for that request, but never expand server-level restrictions.
- **Service endpoints:** Unauthenticated `/health` (liveness) and `/info` (`{"version":"..."}`) endpoints are exposed in HTTP/HTTPS mode.
- **Guides:** See [Self-hosted MCP](https://docs.sonarsource.com/sonarqube-mcp-server/setup/self-hosted) for HTTPS keystore examples and client configs, and [Environment considerations](https://docs.sonarsource.com/sonarqube-mcp-server/setup/environment-considerations) for custom CA certificates (`/usr/local/share/ca-certificates/`), HTTP/HTTPS/SOCKS5 proxies (configured via JVM `-D` system properties in `JAVA_OPTS` or JVM args), and client certificates (mutual TLS).

## Toolsets and tools

MCP clients load every enabled tool's schema into the agent's context on every session. Use `SONARQUBE_TOOLSETS` (and optionally `SONARQUBE_READ_ONLY=true`) to expose only what you need — `projects` is always enabled automatically:

```bash
docker run --init --pull=always -i --rm \
  -e SONARQUBE_TOKEN -e SONARQUBE_ORG \
  -e SONARQUBE_TOOLSETS="issues,quality-gates" \
  -e SONARQUBE_READ_ONLY="true" \
  sonarsource/sonarqube-mcp
```

| Toolset key | Default | Availability | Capabilities |
|-------------|---------|--------------|--------------|
| `projects` | Always on | Cloud & Server | Search projects, branches, pull requests, and Cloud organizations (`list_organizations`) |
| `issues` | Default | Cloud & Server | Search and update SonarQube issues (including Cloud issue deferral and migrated security issues) |
| `security-hotspots` | Default *(deprecated)* | Cloud & Server | Search, inspect, and review Security Hotspots; deprecated on Cloud, Server ≥ 2026.5, and CB ≥ 26.8 in favor of `issues` (`impactSoftwareQualities=["SECURITY"]`) |
| `quality-gates` | Default | Cloud & Server | List quality gates and check project quality gate status |
| `rules` | Default | Cloud & Server | Inspect SonarQube rule details |
| `measures` | Default | Cloud & Server | Retrieve project measures and search metrics |
| `coverage` | Default | Cloud & Server | Find under-covered files and inspect line-by-line coverage |
| `duplications` | Default | Cloud & Server | Find duplicated files and inspect duplication blocks |
| `dependency-risks` | Default | Cloud & Server (SCA; Server ≥ 2025.4 Enterprise) | Search Software Composition Analysis (SCA) dependency risks |
| `agentic-readiness` | Default (stdio) / Opt-in (HTTP) | Cloud only (requires org entitlement) | Start, list, and fetch Agentic Readiness assessments |
| `ide` | Default | Cloud & Server (stdio + IDE bridge) | Analyze files and toggle automatic analysis via SonarQube for IDE |
| `analysis` | Default | Cloud & Server (stdio; HTTP with startup token) | Local snippet analysis (`analyze_code_snippet`, deprecated); also activates IDE/Vortex tools (prefer `vortex` for Vortex) |
| `cag` | Default *(deprecated)* | Cloud & Server (stdio, Vortex entitlement) | Deprecated alias for Vortex context and analysis — use `vortex` instead |
| `vortex` | Opt-in *(recommended)* | Cloud & Server (stdio, combined Vortex entitlement) | Unified toolset for Vortex context (architecture, call flow, guidelines, dependency check) and Vortex analysis (`run_advanced_code_analysis`) |
| `architecture` | Opt-in | Cloud (Team/Enterprise) & Server (≥ 2026.6 Developer+) | Read current/intended architecture, directives, findings, and summaries; replace intended models and manage directives ([docs/architecture.md](docs/architecture.md)) |
| `sources` | Opt-in | Cloud & Server | Read raw file source and SCM information |
| `languages` | Opt-in | Cloud & Server | List supported programming languages |
| `portfolios` | Opt-in | Cloud & Server (`list_enterprises` Cloud only) | List portfolios and Cloud enterprises |
| `system` | Opt-in | Server only | SonarQube Server health, status, info, logs, and ping |
| `webhooks` | Opt-in | Cloud & Server | List and create webhooks |

See the full [Tools reference](https://docs.sonarsource.com/sonarqube-mcp-server/reference/tools) for every tool and parameter, and [Deprecations and removals](https://docs.sonarsource.com/sonarqube-mcp-server/deprecations-and-removals) for migration details.

## Run from JAR or build from source

Prefer the `sonarsource/sonarqube-mcp` container image. To run without Docker (Java 21+, explicit `STORAGE_PATH` required; no npm/`npx` package is published), download a pre-built release JAR from the [SonarSource binaries repository](https://binaries.sonarsource.com/?prefix=Distribution/sonarqube-mcp-server/), or build locally with JDK 21+:

```bash
./gradlew clean build -x test
```

The JAR is written to `build/libs/`. See the [Build guide](https://docs.sonarsource.com/sonarqube-mcp-server/setup/build) for JAR configuration examples and [docs/contributing.md](docs/contributing.md) for our contribution policy.

## Troubleshooting

- **Logs:** Written to `STORAGE_PATH/logs/mcp.log` (`/app/storage/logs/mcp.log` in the container). Set `SONARQUBE_DEBUG_ENABLED=true` to print debug logs to `STDERR` and the log file.
- **Unsupported SonarQube Server version:** Startup fails with `SonarQube server version is not supported, minimum version is SQS 2025.1 or SQCB 25.1` on older Server/Community Build instances (SonarQube Cloud is unaffected).
- **Missing tools or outdated behavior:** Pull the latest image (`docker pull sonarsource/sonarqube-mcp`) and restart your MCP client, or keep `--pull=always`.

For more solutions and support, see [Troubleshooting](https://docs.sonarsource.com/sonarqube-mcp-server/resources/troubleshooting) and [Sonar Community Help](https://docs.sonarsource.com/sonarqube-mcp-server/resources/help).

## Architecture and developer documentation

For contributors and engineers exploring the internals:

- [docs/tool-loading.md](docs/tool-loading.md) — Two-phase startup and background analyzer synchronization
- [docs/stdio-transport-architecture.md](docs/stdio-transport-architecture.md) — Stdio MCP transport lifecycle
- [docs/http-authentication-architecture.md](docs/http-authentication-architecture.md) — Streamable HTTP/HTTPS, token auth, and Auth0 OAuth flow
- [docs/proxied-mcp-servers.md](docs/proxied-mcp-servers.md) — Proxied MCP servers (Vortex context)
- [docs/architecture.md](docs/architecture.md) — Architecture toolset workflows and recovery
- [docs/development/README.md](docs/development/README.md) — Contributor development guides

## Security

To report a security vulnerability, see [SECURITY.md](SECURITY.md).

## Data and telemetry

This server collects anonymous usage data and sends it to SonarSource to help improve the product. No source code or IP address is collected, and SonarSource does not share the data with anyone else. Collection of telemetry can be disabled with the following system property or environment variable: `TELEMETRY_DISABLED=true`. Click [here](telemetry-sample.md) to see a sample of the data that are collected.

## License

Copyright 2025 SonarSource.

Licensed under the [SONAR Source-Available License v1.0](https://www.sonarsource.com/license/ssal/). Using the SonarQube MCP Server in compliance with this documentation is a Non-Competitive Purpose and so is allowed under the SSAL.

Your use of SonarQube via MCP is governed by the [SonarQube Cloud Terms of Service](https://www.sonarsource.com/legal/sonarcloud/terms-of-service/) or [SonarQube Server Terms and Conditions](https://www.sonarsource.com/legal/sonarqube/terms-and-conditions/), including use of the Results Data solely for your internal software development purposes.
