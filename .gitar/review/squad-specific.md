# MCP server review focus

- Check changed tool names, input schemas, required fields, defaults, output shapes, and annotations against actual invocations and advertised behavior.
- Check availability separately for stdio and HTTP; intentionally unsupported combinations are not regressions.
- Trace HTTP credentials, server selection, and authorization within each request; prevent cross-client leaks or reuse of stdio-only context.
- Flag a missing test only for a new feature with a concrete risk of serious user impact. Verify that existing tests miss the scenario and state the trigger and expected outcome. Stay silent if coverage is uncertain or another finding already covers the risk.
