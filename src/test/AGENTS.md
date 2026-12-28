# Unit and integration tests

- Add regression tests for changed behavior, using the nearest existing tests as the pattern.
- The harness tags each `@SonarQubeMcpServerTest` as `integration`. By default, exercise MCP-facing behavior through the full MCP stack with `@SonarQubeMcpServerTest` and `SonarQubeMcpServerTestHarness`. Drive tests through the MCP client, use real application classes, and stub SonarQube's HTTP API with WireMock.
- Use plain unit tests for isolated logic such as validation or transformations, or when reproducing a case through the harness would require disproportionate setup. Use real internal collaborators and avoid mocking project classes.
- Add [E2E coverage](../../its/AGENTS.md) when you need to verify the real SonarQube API contract through MCP, for example to check compatibility with a specific Server version.
- When practical, structure tests as Arrange–Act–Assert (AAA). Set up the inputs and fixtures, exercise the behavior, then assert the result.
- Use `assertResultEquals` for JSON text in tool tests. Name tests `it_should_<behavior>`.
- Exercise the advertised schema through the MCP client, not only direct `execute()` calls. Cover annotations, happy paths, relevant permission/backend errors, and empty results.
- For availability changes, cover opt-in/default behavior, supported and unsupported versions/deployments, read-only mode, and HTTP/stdio. Check both listing and direct invocation where restrictions differ.
- Set explicit versions in compatibility tests. A shared mock default or fabricated endpoint is not evidence that a real Server release supports the feature.
- For validation/output changes, include boundary values, malformed known data, valid nested structures, and large nested lists. Exercise pagination and detail retrieval after truncation.
- Keep unit and integration tests isolated with temporary storage, fake credentials, and stubbed services. Keep telemetry disabled by default. Use a local collector for tests that enable it.
- Use synthetic test data. Keep real credentials, customer data, and nonpublic internal information out of fixtures, logs, failure messages, test reports, and CI artifacts. Emit only the sanitized details needed to diagnose failures.
- Run focused tests while iterating, then the affected suites. Tests for shared helpers must cover existing consumers; do not weaken assertions or change unrelated fixtures just to get green results.
