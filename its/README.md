# E2E and transport tests

The E2E suites exercise the packaged MCP server against SonarQube Cloud EU
Staging and disposable SonarQube Server instances. The transport suite covers
stdio, HTTP, and proxied servers.

## Run locally

Use Java 21. The transport and proxy container suites require Docker.
The Server E2E tests use Orchestrator and default to Community Build locally. Set
`TMPDIR` to a filesystem with free space if the default temporary volume is nearly full.
Install Maven for suites that run an analysis. The analyzed project fixtures require Git 2.28 or later.
Suites that launch the native Vortex binary
directly require Linux. For the Cloud and transport suites, provide the staging
credential from Vault through `SONARCLOUD_IT_TOKEN`. Its user must belong to
the `sonarlint-it` organization, which must contain at least one project.

From the repository root, run all three tasks or select a test class by name.

```bash
./gradlew :its:cloudE2ETests :its:serverE2ETests :its:transportTests
./gradlew :its:serverE2ETests --tests '*TestClassName'
```

These suites run separately from `./gradlew test` and `./gradlew build`.

## CI and test data

The Build workflow skips E2E and transport tests for documentation-only PRs.
Run the workflow manually on your branch to run those tests for a documentation change.

CI fetches the Cloud credential from Vault and tests the published build.
Suites that write to staging provision private test resources and remove them
during teardown. A cancelled or killed job can leave them behind. Disposable
Server suites generate their own credentials.
Each Server suite runs Enterprise 2025.1 and the latest promoted development build
in CI. For a local licensed run, point `MCP_SERVER_IT_ORCHESTRATOR_CONFIG`
at a protected Orchestrator properties file. Set `github.token` in that file for
license activation. For `-PserverItVersion=DEV`, also set `orchestrator.artifactory.url`
and `orchestrator.artifactory.accessToken`. For `-PserverItVersion=2025.1.0.102418`,
set `MCP_SERVER_IT_DISTRIBUTION` to the official `sonarqube-enterprise-2025.1.0.102418.zip`
and keep the original file name.

