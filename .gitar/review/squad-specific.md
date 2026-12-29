# MCP server review focus

- Check changed tool names, input schemas, required fields, defaults, output shapes, and annotations against actual invocations and advertised behavior.
- Check availability separately for stdio and HTTP; intentionally unsupported combinations are not regressions.
- Trace HTTP credentials, server selection, and authorization within each request; prevent cross-client leaks or reuse of stdio-only context.
- When reviewing new features, consider whether automated tests cover the main user journeys, relevant failure and recovery paths, and supported configurations affected by the change. Focus on scenarios that could regress unnoticed even if all existing tests pass. Check existing coverage first. Describe the missing scenario and expected behaviour, and avoid generic requests for additional tests.
