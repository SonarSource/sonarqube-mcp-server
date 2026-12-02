# Integration Tests (ITS)

Integration tests for the SonarQube MCP Server.

## Running Tests

```bash
# From project root
./gradlew :its:integrationTest
```

**Note**: Integration tests are NOT run by default in `./gradlew test` or `./gradlew build`.

Public CI publishes aggregate integration test counts. Run the selected suite
locally to inspect detailed output. CI supplies the Cloud staging token from
Vault. Do not add credential values to test files or fixtures.

## Prerequisites

- Docker installed and running
- Java 21

## Test Structure

```
its/
├── build.gradle.kts
├── src/test/
│   ├── java/org/sonarsource/sonarqube/mcp/its/
│   │   ├── HttpTransportITest.java      # HTTP transport tests
│   │   ├── StdioTransportITest.java     # STDIO transport tests
│   │   └── ...
│   └── resources/
│       ├── proxied-mcp-servers-its.json
│       └── binaries/
│           └── sonar-context-augmentation    # Alpine Linux binary (Rust, musl)
```

## Architecture

Tests use [Testcontainers](https://www.testcontainers.org/) to run the server and proxied server binary in Alpine Linux containers.

The `sonar-context-augmentation` binary is compiled for Alpine Linux (musl libc) and cannot run directly on most host systems.

## Test Container Dependencies

The following dependencies are automatically installed in test containers to match the production Dockerfile:
- **nodejs**: Runtime dependencies
- **wget**: HTTP testing utility

## HTTP authentication against Staging

`HttpTransportITest` starts the current application JAR in two containers using
`McpServerTestContainers`: one with legacy authentication and one with OAuth configured.
The tests call the containers' mapped HTTP ports; their Cloud API calls go to Staging.
The existing HTTP CI job runs this class against the JAR built by the PR.

Set `SONARCLOUD_IT_TOKEN` to the existing Staging integration-test user token, supplied
through your secret manager or environment. The user must belong to `sonarlint-it`,
which must contain at least one project. No additional OAuth credentials are required.

```bash
./gradlew :its:integrationTest --tests 'org.sonarsource.sonarqube.mcp.its.HttpTransportITest'
```

The tests initialize an MCP client, list read-only tools, and read the user's organizations
and projects through both `Authorization: Bearer` and `SONARQUBE_TOKEN`, with and without
OAuth configuration. They verify that missing credentials receive HTTP 401 and that invalid
legacy tokens fail a protected Cloud read. Container-wide tokens are cleared so requests
must use the supplied credentials.

OAuth discovery checks the container's unauthenticated Bearer challenge and local metadata
endpoint, including the canonical Staging resource, issuer, scopes, and bearer method.
The OAuth container uses placeholder exchange-client credentials because discovery and
legacy requests do not use token exchange. These tests do not validate live OAuth login,
JWT verification, or token exchange; those flows have separate mocked unit coverage.
All live Cloud requests in this class are reads against Staging.

## Catalog tools against Staging

`StagingCatalogITest` launches the current MCP JAR over stdio and calls
`list_languages`, `search_metrics`, `show_rule`, and `list_quality_gates` against
SonarQube Cloud EU Staging. Use the same `SONARCLOUD_IT_TOKEN` as the HTTP tests.
The catalog tests do not create projects or need Docker.

```bash
./gradlew :its:integrationTest --tests '*StagingCatalogITest'
```

## Analyzed project tools against Staging

`StagingProjectITest` creates a temporary private project in `sonarlint-it`,
runs a real Maven analysis of `its/projects/mcp-staging-java`, and waits for the
analysis to finish. The tests read the main branch, quality gate, lines of code
and a known issue through the packaged MCP server. The first analysis has
no evaluated quality gate. Teardown deletes the project's exact generated key.

Install Maven and set `SONARCLOUD_IT_TOKEN` for a staging user with permission
to create, analyze, and delete projects in the organization.

```bash
./gradlew :its:integrationTest --tests '*StagingProjectITest'
```

## Source and SCM tools against Staging

`StagingSourceITest` uses the analyzed Java project to check that raw source
matches the fixture file and that per-line SCM data contains its Git revision.
The fixture creates a local Git repository in the test's temporary directory.

```bash
./gradlew :its:integrationTest --tests '*StagingSourceITest'
```

## Issue triage against Staging

`StagingIssueTriageITest` finds the known Java issue in the run's project,
accepts and reopens it through MCP, and verifies each state through MCP search.
The test user needs permission to administer issues in its project.

```bash
./gradlew :its:integrationTest --tests '*StagingIssueTriageITest'
```

## Webhook tools against Staging

`StagingWebhooksITest` creates and lists a project webhook through MCP.
The test uses a reserved callback hostname and does not analyze the project,
so it does not trigger a delivery. Teardown deletes the webhook and project.

```bash
./gradlew :its:integrationTest --tests '*StagingWebhooksITest'
```

## Connected snippet analysis against Staging

`StagingConnectedAnalysisITest` forces local analysis, lets the packaged
server download its analyzers, and analyzes Java against a run-owned
staging project's active quality profile.

```bash
./gradlew :its:integrationTest --tests '*StagingConnectedAnalysisITest'
```

## Vortex against Staging

`StagingVortexITest` uses the downloaded Linux Context Augmentation binary
and a run-owned, analyzed project. It exercises project guidance and
advanced analysis through the packaged MCP server.

```bash
./gradlew :its:integrationTest --tests '*StagingVortexITest'
```

## Vortex dependency checks against Staging

`StagingVortexDependencyITest` checks a known Maven package version through
the packaged MCP server and Linux Context Augmentation binary. It reads
advisory data using a temporary private staging project with an analyzed
main branch. Teardown deletes the project. The package is identified by
its Package URL.

```bash
./gradlew :its:integrationTest --tests '*StagingVortexDependencyITest'
```
