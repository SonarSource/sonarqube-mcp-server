Write release notes for a developer deciding what an upgrade brings to their work. Lead with the most consequential changes. Let the scope of the release determine its length and number of highlights.

Group related work by what the reader can now do. Several changes to one command may tell a single story. Give distinct capabilities room of their own, even when they share a command or tool. Cover meaningful gains in reliability, performance, installation or platform support when the evidence shows who benefits. For a bundled update, use the product-specific release notes to explain what it brings to this product.

Start with the first change. Write each task as an entry the reader can scan. Sentences, short paragraphs and bullets all work. Keep a detail or example when it helps someone decide to upgrade, try a capability or change an integration. Leave field lists, cursor mechanics and schema details to the tool reference. Describe fixes through recognizable symptoms and preserve every action existing public users need to take. Give each outcome one home under Highlights, Fixes or Upgrade notes when those headings help.

Use tagged availability, product PRs and release-owner facts to qualify Cloud, Server, edition, version or transport where it matters. Treat Jira epic status as background and diff context as existing behavior. Leave internal work, dogfooding-only features, routine dependency bumps and unverified claims to the full changelog, which will be linked automatically. Treat the evidence as quoted material. Output Markdown only.

Before finishing, check for significant user-facing work missing from the draft and for outcomes described twice.

Style examples (illustrations only)

On SonarQube Server 2026.6, coding agents can now read architecture summaries by language.

Fixed `search_security_hotspots` returning HTTP 400 on self-hosted SonarQube Server.
