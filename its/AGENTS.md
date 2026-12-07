# Integration tests

- Read [Java conventions](../src/AGENTS.md) and [test guidance](../src/test/AGENTS.md); these also apply here.
- Use Testcontainers for transport and proxy tests and Orchestrator for local SonarQube Server tests.
- Run `./gradlew :its:integrationTest` for transport, proxy, and staging tests or `./gradlew :its:serverIntegrationTest` for Server tests with Java 21. Docker is required for transport and proxy tests. Select a class with `--tests`. Root `test` and `build` do not run these suites.
- Keep Server versions explicit when testing compatibility boundaries. Preserve coverage for the oldest supported behavior when adding a newer fixture.
- Keep credentials fake and telemetry isolated. Changes to container setup, startup, auth, or transports need the relevant integration coverage; report unavailable Docker/dependencies rather than claiming a pass.
