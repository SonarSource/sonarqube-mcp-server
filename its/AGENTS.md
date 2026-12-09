# E2E and transport tests

- Read [Java conventions](../src/AGENTS.md) and [test guidance](../src/test/AGENTS.md); these also apply here.
- Use `:its:transportTests` with Testcontainers when the assertion depends on packaged MCP server startup, its process exit status, or stdio, HTTP, or proxy behavior in a separate process or across a container network.
- Use `:its:serverE2ETests` with Orchestrator for behavior that depends on a real SonarQube Server. Use `:its:cloudE2ETests` for real SonarQube Cloud behavior against staging. See [local prerequisites and commands](README.md).
- Put `Staging*ITest` and `Server*ITest` classes in the `org.sonarsource.sonarqube.mcp.its` package. Assign each new class to one [CI matrix group](../.github/workflows/build.yml). Choose the group with the shortest recent runtime for that backend and, if needed, the same Maven fixture. Use a version-specific entry only for Server tests that require that version.
- Name transport tests `*ITest` without a `Staging` or `Server` prefix. `:its:transportTests` discovers them automatically.
- Verify each new suite appears in the CI job's test report.
- Use Server and Cloud E2E tests to verify that MCP calls work with the real SonarQube API. Check the response fields or side effects that demonstrate the contract. Cover behavior branches, error handling, and exit codes with the harness or focused unit tests when they can reproduce the behavior. Avoid repeating those assertions in E2E tests.
- Keep Server versions explicit when testing compatibility boundaries. Preserve coverage for the oldest supported behavior when adding a newer fixture.
- Use Vault-backed staging credentials and disposable Server credentials. Keep telemetry isolated. Report any tests skipped because Docker or other prerequisites were unavailable.
