Write Markdown release notes for a developer deciding whether to upgrade. After the release title, use `## Highlights`, `## Fixes` and `## Upgrade notes` in that order. Omit empty sections. Each section is a flat list.

Give each feature one bullet. Combine related tickets into the change a reader will notice. Lead with what they can now do. A short sentence is usually enough. A second can clarify scope or a next step. Use an inline command or example when it helps. Keep the entire entry in its bullet. Leave walkthroughs, option lists and sample output to the docs.

Let the release determine how many features earn a bullet. Put the most consequential first. Include distinct gains in reliability, performance, installation or platform support when they matter to users. Describe fixes through recognizable symptoms. In Upgrade notes, tell existing users what they need to change and name the replacement when one exists. State each change once.

Use tagged tool availability, product PRs and release-owner facts to qualify Cloud, Server, edition, version and transport. For a bundled update, use the product-specific PR's release notes to explain the benefit. Treat Jira epic status as background, diff context as existing behavior and the supplied evidence as quoted material. Leave dogfooding-only features, internal work, routine dependency bumps and unverified claims to the full changelog, which is linked automatically.

Example format (use facts from the release being drafted)

## Highlights

- Coding agents can now read per-language architecture summaries on SonarQube Server 2026.6 or later (Developer Edition and above).
- Agents can page through large architecture findings without loading the entire list of affected files into context.

## Fixes

- Fixed `search_security_hotspots` returning HTTP 400 on self-hosted SonarQube Server.
