# E2E and transport tests

- Read [Java conventions](../src/AGENTS.md) and [test guidance](../src/test/AGENTS.md); these also apply here.
- Use Testcontainers for transport and proxy tests and Orchestrator for local SonarQube Server tests.
- Run `:its:cloudE2ETests` for Cloud staging, `:its:serverE2ETests` for disposable Server instances, or `:its:transportTests` for transport and proxy tests. See [local prerequisites and commands](README.md).
- Keep Server versions explicit when testing compatibility boundaries. Preserve coverage for the oldest supported behavior when adding a newer fixture.
- Use Vault-backed staging credentials and disposable Server credentials. Keep telemetry isolated. Changes to container setup, startup, auth, or transports need the relevant integration coverage; report unavailable Docker/dependencies rather than claiming a pass.
