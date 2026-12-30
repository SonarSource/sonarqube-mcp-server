---
title: Testing
description: Which test level to choose, the harnesses to use, what to fake and how to run tests.
---

# Testing

Test through the public entry point: the MCP client, or the packaged server for E2E and transport tests.

## Choose a test level

Integration tests are the default. Each other level needs the reason given here.

- The harness tags each `@SonarQubeMcpServerTest` as `integration`. By default, exercise MCP-facing behavior through the full MCP stack with `@SonarQubeMcpServerTest` and `SonarQubeMcpServerTestHarness`. Drive tests through the MCP client, use real application classes, and stub SonarQube's HTTP API with WireMock.
- Use plain unit tests for isolated logic such as validation or transformations, or when reproducing a case through the harness would require disproportionate setup. Use real internal collaborators and avoid mocking project classes.
- Add [E2E coverage](#e2e-and-transport-tests) when you need to verify the real SonarQube API contract through MCP, for example to check compatibility with a specific Server version.

## Harnesses and fixtures

| Need | Use |
|---|---|
| Server driven by an MCP client over in-memory stdio | `SonarQubeMcpServerTestHarness.newClient()`, in `src/test/java/org/sonarsource/sonarqube/mcp/harness/` |
| Stubs and received requests of the SonarQube API | `getMockSonarQubeServer()`, a WireMock wrapper (`MockWebServer`) |
| Results and tool errors | `SonarQubeMcpTestClient` (`assertResultEquals`, `assertToolExecutionError`, `assertMissingRequiredArgument`) |
| Analyzers | `harness.withPlugins()`; outside Gradle, run `./gradlew prepareTestPlugins` first |
| Proxied MCP server | `src/test/resources/test-mcp-server.py` (needs Python) |
| Packaged server in a container (transport) | `McpServerTestContainers`, in `its/src/test/java/org/sonarsource/sonarqube/mcp/its/` |
| Disposable SonarQube Server (E2E) | `LocalSonarQubeServer`, with `ServerProject` for projects and analyses |
| SonarQube Cloud staging (E2E) | `SonarCloudStagingTestClient` for calls, `SonarCloudStagingProject` for provisioned projects |

- `SONARQUBE_ORG` in the client environment selects Cloud. Without it the harness stubs a Server, whose version `SONARQUBE_VERSION` sets.
- Call the harness `stub*` entitlement and feature-flag methods before `newClient()`.
- `@SonarQubeMcpServerTest` is itself a `@Test`. For `@ParameterizedTest`, register the harness with `@RegisterExtension` and add `@Tag("integration")`.
- `newClient()` covers stdio only. For HTTP, call `prepareMockWebServer(environment)`, then start `SonarQubeMcpServer` with `SONARQUBE_TRANSPORT=http` and `SONARQUBE_HTTP_PORT=0`, and shut it down; see `SonarQubeMcpServerHttpTest`.

## Writing tests

- Add regression tests for changed behavior, using the nearest existing tests as the pattern.
- When practical, structure tests as Arrange–Act–Assert (AAA). Set up the inputs and fixtures, exercise the behavior, then assert the result.
- Use `assertResultEquals` for JSON text in tool tests. Name tests `it_should_<behavior>`.
- Exercise the advertised schema through the MCP client, not only direct `execute()` calls. Cover annotations, happy paths, relevant permission/backend errors, and empty results.
- For availability changes, cover opt-in/default behavior, supported and unsupported versions/deployments, read-only mode, and HTTP/stdio. Check both listing and direct invocation where restrictions differ.
- Set explicit versions in compatibility tests. A shared mock default or fabricated endpoint is not evidence that a real Server release supports the feature.
- For validation/output changes, include boundary values, malformed known data, valid nested structures, and large nested lists. Exercise pagination and detail retrieval after truncation.

## Fake and real

In unit and integration tests, stub what is outside the server, such as the SonarQube API and telemetry, and run the server's own classes for real.
Transport tests run the packaged JAR; `ProxiedServerITest` runs the native Vortex binary against a WireMock container.
E2E tests use a real SonarQube Server or SonarQube Cloud staging.

- Keep unit and integration tests isolated with temporary storage, fake credentials, and stubbed services. Keep telemetry disabled by default. Use a local collector for tests that enable it.
- Use synthetic test data. Keep real credentials, customer data, and nonpublic internal information out of fixtures, logs, failure messages, test reports, and CI artifacts. Emit only the sanitized details needed to diagnose failures.

## Avoid

- Mocking project classes. Existing tests that do so are not the pattern for new tests.
- E2E or transport tests for behavior that the harness or a unit test can reproduce.

## E2E and transport tests

Prerequisites and local commands are in [the E2E guide](../its/README.md).

- Use `:its:transportTests` with Testcontainers when the assertion depends on packaged MCP server startup, its process exit status, or stdio, HTTP, or proxy behavior in a separate process or across a container network.
- Use `:its:serverE2ETests` with Orchestrator for behavior that depends on a real SonarQube Server. Use `:its:cloudE2ETests` for real SonarQube Cloud behavior against staging. See [local prerequisites and commands](../its/README.md).
- Use Server and Cloud E2E tests to verify that MCP calls work with the real SonarQube API. Check the response fields or side effects that demonstrate the contract. Cover behavior branches, error handling, and exit codes with the harness or focused unit tests when they can reproduce the behavior. Avoid repeating those assertions in E2E tests.
- Put `Staging*ITest` and `Server*ITest` classes in the `org.sonarsource.sonarqube.mcp.its` package. Assign each new class to one [CI matrix group](../.github/workflows/build.yml). Choose the group with the shortest recent runtime for that backend and, if needed, the same Maven fixture. Use a version-specific entry only for Server tests that require that version.
- Name transport tests `*ITest` without a `Staging` or `Server` prefix. `:its:transportTests` discovers them automatically.
- Verify each new suite appears in the CI job's test report.
- Keep Server versions explicit when testing compatibility boundaries. Preserve coverage for the oldest supported behavior when adding a newer fixture.
- Use Vault-backed staging credentials and disposable Server credentials. Keep telemetry isolated. Report any tests skipped because Docker or other prerequisites were unavailable.

## Run

- Run focused tests while iterating, then the affected suites. Tests for shared helpers must cover existing consumers; do not weaken assertions or change unrelated fixtures just to get green results.

```bash
./gradlew test --tests "org.sonarsource.sonarqube.mcp.tools.branches.ListBranchesToolTests"
./gradlew :its:transportTests --tests '*ProxiedServerITest'
```
