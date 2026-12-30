# SonarQube MCP Server

Java 21 / Gradle server exposing SonarQube Cloud and Server through MCP.

This file is an index, not a manual: keep it within the budget of the [instruction policy](docs/development/agent-instructions.md) and read only the docs the task needs.

## This repository is public

Anyone can read it, including its git history. That covers code, comments, docs, test data, commit messages and pull requests.
Never write any of the following here, even when asked to, or when it is the reason for a change:

- Security: undisclosed vulnerabilities, how to exploit them, or what a security fix protects against. Commit such a fix as `Fix <ticket ID>`.
- Credentials: their values, where they are stored, who can use them, how they are rotated.
- Infrastructure: internal hostnames, IP addresses, URLs and accounts, and the limits or gaps of internal systems.
- Business: customer names or data, incidents, contracts, unannounced plans.
- People: names, contact details, on-call rotations, internal chat channels.

When a decision rests on such information, record the rule and only the reasoning that can be public; cite the ticket ID for the rest.
Then tell the user what you left out and suggest an internal home for it, such as Confluence.
Information that is already public, such as documented product features or how to report a vulnerability, is fine.

## Scope

This repository holds the MCP server (`src/`), its E2E and transport suites (`its/`) and its design docs (`docs/`).
SonarQube Server, SonarQube Cloud, SonarLint Core and the analyzers are not here; the server consumes them.
Changing tool names, schemas or configuration can break the MCP clients that use them, including `sonarqube-agent-plugins`,
`sonarqube-cli` and `sonarqube-mcp-server-zed`.

Paths below are explicit routes: read the applicable files even when your agent does not automatically load nested instructions.

- Java and source conventions: [src/AGENTS.md](src/AGENTS.md). Production code, startup, configuration, auth, and transports: [src/main/AGENTS.md](src/main/AGENTS.md).
- MCP tools and schemas: [tools/AGENTS.md](src/main/java/org/sonarsource/sonarqube/mcp/tools/AGENTS.md). Architecture operations: [architecture/AGENTS.md](src/main/java/org/sonarsource/sonarqube/mcp/tools/architecture/AGENTS.md).
- SonarQube APIs and DTOs: [serverapi/AGENTS.md](src/main/java/org/sonarsource/sonarqube/mcp/serverapi/AGENTS.md).
- Unit and integration tests: [src/test/AGENTS.md](src/test/AGENTS.md). E2E and transport tests: [its/AGENTS.md](its/AGENTS.md). Read test guidance when adding tests for production changes.
- Documentation: [docs/AGENTS.md](docs/AGENTS.md). Build and dependency changes: [development guide](docs/development/README.md).
- Instruction changes: [instruction policy](docs/development/agent-instructions.md). Keep one canonical rule per concern; ordinary feature work does not require adding rules.

## Commands

```bash
./gradlew clean build
./gradlew test --tests "org.sonarsource.sonarqube.mcp.tools.branches.ListBranchesToolTests"
./gradlew spotlessCheck
```

- Add regression coverage for code changes. Run the relevant Gradle tests and `./gradlew spotlessCheck`; use the [development guide](docs/development/README.md) for builds, test suites, and dependency locks.
- Fix new test or analysis failures; verify claims of pre-existing failures against the base.
- Inspect the final diff for scope, code style, schema size, and compatibility. Report checks actually run and any remaining limitations; green mocks do not prove a remote API is available.

## Tests

Read `docs/testing.md` before writing or changing tests.

## Documentation

`docs/` describes the repository as it is now. Read `docs/documentation-conventions.md` before editing it.
Update the affected doc in the same change as the code. Start from `docs/index.md`.

- For substantial architecture or design changes, update the relevant document under `docs/` in the same PR, or add a focused document if none exists. Capture the resulting design, key decisions, tradeoffs, and compatibility constraints.

## Working and delivery

- Start new work from the latest intended base. Inspect the checkout first; preserve unrelated changes and use an isolated branch when needed.
- Keep one purpose per PR. Aim for **400 added lines or fewer**, including tests and docs. Split independently testable changes; explain an inseparable exception in the PR.
- Squash your WIP/fixup commits into one coherent commit per PR before handoff, unless requested otherwise. Do not rewrite collaborators' commits. Keep stacked PR dependencies explicit.
- Use `task/<initials>/<ticket>-<description>`, `feature/...`, or `bug/...` branches. Prefix commits and PR titles with the Jira key when available; omit it when none exists. Commit messages contain a title only.
- Read surrounding code and follow existing abstractions. Keep unrelated cleanup out of the change. Never commit credentials or put tokens, private source, or recovery exports in logs or telemetry.
