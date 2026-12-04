# Integration tests

The integration tests exercise the packaged SonarQube MCP Server through its
MCP transports. They cover the server and its proxied tools using SonarQube
Cloud EU Staging and disposable SonarQube instances.

## Run locally

Use Java 21. The transport and proxy container suites require Docker.
The Server integration tests use Orchestrator and default to Community Build locally. Set
`TMPDIR` to a filesystem with free space if the default temporary volume is nearly full.
Install Maven for suites that run an analysis. The analyzed project fixtures require Git 2.28 or later.
Suites that launch the native Vortex binary
directly require Linux. For Cloud staging tests, provide the integration
credential from Vault through `SONARCLOUD_IT_TOKEN`. Its user must belong to
the `sonarlint-it` organization, which must contain at least one project.

From the repository root, run both tasks for the full suite or select a test class by name.

```bash
./gradlew :its:integrationTest :its:serverIntegrationTest
./gradlew :its:integrationTest --tests '*TestClassName'
./gradlew :its:serverIntegrationTest --tests '*TestClassName'
```

Integration tests run separately from `./gradlew test` and `./gradlew build`.

## CI and test data

CI fetches the Cloud credential from Vault and tests the published build.
Suites that write to staging provision private test resources and remove them
during teardown. A cancelled or killed job can leave them behind. Disposable
Server suites generate their own credentials.
Each Server suite runs Enterprise 2025.1 and the latest promoted development build
in its integration job. For a local licensed run, point `MCP_SERVER_IT_ORCHESTRATOR_CONFIG`
at a protected Orchestrator properties file. Set `github.token` in that file for
license activation. For `-PserverItVersion=DEV`, also set `orchestrator.artifactory.url`
and `orchestrator.artifactory.accessToken`. For `-PserverItVersion=2025.1.0.102418`,
set `MCP_SERVER_IT_DISTRIBUTION` to the official `sonarqube-enterprise-2025.1.0.102418.zip`
and keep the original file name.

Reproduce a failed suite locally to inspect detailed output.
