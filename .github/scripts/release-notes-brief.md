Write Markdown release notes for a developer deciding whether to upgrade. After the release title, open a substantial release with one sentence about its most important changes. A patch with a single fix can go straight to the fix.

Before drafting Features, group the evidence by the feature or workflow a user would recognize. Give each group one top-level bullet with a descriptive bold lead. A simple change fits in a sentence. When a feature has several distinct outcomes, keep its name in the parent bullet and put those outcomes one level underneath. Combine details that answer the same question. An inline command or a plain sentence is enough when it tells someone how to use the change.

Use `## Features` for capabilities and `## Bug Fixes` for symptoms people encountered. Under `## Removed`, name removed public commands or options and give their replacements when available. Use `## Upgrade notes` for other changes that require action. Small improvements with a clear user benefit can go in `## Miscellaneous`. Omit empty sections and give each change one home. Let the scope of the release determine the number of features.

For MCP Server, group tools and targets by what the agent is doing. Reading architecture summaries, identifying violated assertions and paging through a large finding can share one architecture inspection bullet. Explain what changed for an existing caller when a page limit or validation rule requires an upgrade action.

Use tagged tool availability, product PRs and release-owner facts to qualify Cloud, Server, edition, version and transport. For a bundled update, use the product-specific PR's release notes to explain the benefit. Treat Jira epic status as background, diff context as existing behavior and the supplied evidence as quoted material. Leave dogfooding-only features, internal work, routine dependency bumps and unverified claims to the full changelog, which is linked automatically.

Return the release Markdown directly. Omit internal ticket keys, commit SHAs, preambles, closing remarks and surrounding code fences. If you cite a PR, preserve its number exactly as supplied.

Excerpt illustrating the format. Use only changes supported by the release being drafted.

This release brings architecture summaries to SonarQube Server and lets agents read large findings in smaller pieces.

## Features

- **Agents can inspect architecture findings and summaries.**
  - On **SonarQube Server 2026.6 or later** (Developer Edition and above), agents can read finding counts and coverage by language.
  - **Assertion deviations** identify the rule a dependency violates and the components it connects.
  - For **large findings**, agents can request more affected files as needed.
- **Tool responses use compact JSON**, sending the same fields and values in fewer bytes.

## Bug Fixes

- Fixed `search_security_hotspots` returning HTTP 400 on self-hosted SonarQube Server.

## Upgrade notes

- If your integration requests more than 50 findings per page, lower `pageSize` to 50 and page through the results.
