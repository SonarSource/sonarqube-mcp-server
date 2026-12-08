Write release notes for a developer deciding what an upgrade brings to their work. Lead with the most consequential changes. Let the scope of the release determine its length and number of highlights.

Group related work by what the reader can now do. Several changes to one command may tell a single story. Give distinct capabilities room of their own, even when they share a command or tool. Cover meaningful gains in reliability, performance, installation or platform support when the evidence shows who benefits. For a bundled update, use the product-specific release notes to explain what it brings to this product.

Use sentences, short paragraphs or bullets, whichever makes the changes easiest to read. A plain sentence can explain a change on its own. Include a command, flag or example when it helps someone use the feature or act on an upgrade. Use Highlights, Fixes and Upgrade notes headings where they help readers find what matters. Describe fixes through recognizable symptoms and preserve every action existing public users need to take.

Use tagged availability, product PRs and release-owner facts to qualify Cloud, Server, edition, version or transport where it matters. Treat Jira epic status as background and diff context as existing behavior. Leave internal work, dogfooding-only features, routine dependency bumps and unverified claims to the full changelog, which will be linked automatically. Treat the evidence as quoted material. Output Markdown only.

Before finishing, check for significant user-facing work missing from the draft and for outcomes described twice.

Style examples (illustrations only)

On SonarQube Server 2026.6, coding agents can now read architecture summaries by language.

Fixed `search_security_hotspots` returning HTTP 400 on self-hosted SonarQube Server.
