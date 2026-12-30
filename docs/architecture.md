---
title: Architecture workflows and API behavior
description: Output, validation and recovery behavior of the Architecture tools.
---

# Architecture workflows and API behavior

[Tool reference and setup](../README.md#architecture). This document contains the detailed output, validation and recovery behavior for Architecture workflows.

**Availability:** Enable `architecture` in `SONARQUBE_TOOLSETS` for stdio or HTTP. Cloud requires a Team or Enterprise plan. Server requires 2026.6 or later and Developer edition or higher; the tools are not available on older Server versions or Community Build.

The Server build must expose the public `/api/v2/components/projects` lookup and the public Architecture APIs, and accept lowercase language values (backend fix SONARCH-3426). Adding the project lookup alone does not enable these operations. Unavailable endpoints fail when called; use the tool schema advertised by the running MCP build. On private projects (Cloud and Server), reading intended architecture and directives needs Browse and See Source Code; without them the lists come back empty instead of refused.

- **architecture_get** - Read current dependencies, intended groups and constraints, project directives, findings, per-language finding counts and coverage when supported. Findings are read from the latest main-branch analysis. Current views show at most 150 nodes; narrow the view with `component` or `language`. Omitted siblings may remain undiscoverable, so a capped view is not a complete graph export. `omittedNodes` counts nodes excluded by limits within the requested component/depth, not deeper descendants. Every returned node includes `descendants` and `truncated` navigation metadata; the five `drillDown` entries are suggestions. Selecting a leaf returns an explanatory message.

  For per-language finding counts, use `target: summary` with an optional `language`. Counts come from the latest main-branch analysis; `component`, `depth`, paging, `category`, `type` and `directiveId` are rejected. The response includes totals and counts by type for deviations, flaws and smells. Deviations include `assertionDeviation` when the server reports it; a dependency flagged by both an assertion and the intended model counts in `relationshipDeviation` and `assertionDeviation`, and twice in `total`. Servers that do not report assertion deviations omit the field; that does not mean zero. Unsupported languages are skipped and counted in `skippedSummaries`. An empty list with no skipped languages means no summary is visible; it does not prove there are no findings. When supported, the summary includes per-language coverage and artifact counts. Combined counts are shown only when complete; a combined percentage is not available for multiple non-empty languages. Missing values do not mean zero.

  Directive pages return `view: "summary"`: all matching page entries and their exact operation keys, origin and IDs, without descriptions. `descriptionOmitted` indicates whether a description is stored; use `directiveId` for the complete record. Summaries are not full exports. The default remains 50; pages are limited to 50 entries. Requests above 50 fail instead of being silently clamped. When reducing `pageSize`, restart at `pageIndex: 1` and continue paging. Backend totals are unchanged. This limit applies only to MCP list reads; write preflight and CLI pagination are unchanged. Backend pages still contain full records; this reduces tool output, not API transfer. Long keys and large pages can still produce large responses.

  For a focused dependency query, supply both `from` and `to` with exact current keys, without `component`. The query includes descendants and preserves direction. `depth` defaults to 1 (direct children, retaining leaves); use a returned pair or increase depth for detail. Matching leaf-level dependencies are aggregated before pagination, independent of the overview node cap. Ancestor/descendant aggregate rows are omitted; increase depth to inspect internal dependencies. Each page returns dependency keys/weights, `paging` metadata including the total, and `revision`; compare revisions before combining pages and restart if changed. Specify `language` if the pair matches multiple graphs. Container-level relationships overlapping both selected subtrees are rejected in this mode. Unrelated relationships are ignored. Matching graphs reject duplicate node IDs or ambiguous keys because complete dependency pages require unambiguous edge identities; the overview is best-effort. Counts limit rows, not bytes or tokens.

  Malformed or incomplete Architecture responses are reported as API errors with validation details. These errors do not infer an unsupported deployment or recommend an upgrade. Authentication, permission, missing-resource and server errors retain their own context; empty results alone are not errors. These diagnostics do not probe versions or make additional requests.

  Current graph reads are limited to two concurrent calls per tool instance. Additional calls wait up to five seconds for capacity before returning a busy error. Each accepted call still downloads and processes the full selected graph.

  Parameters:
  - `target` - `current`, `intended`, `directives`, `findings` or `summary` - _Required Enum_
  - `projectKey` - The project key - _Required String_ _(Ignored when `SONARQUBE_PROJECT_KEY` is defined)_
  - `organization` - SonarQube Cloud organization key when none is configured; required for `current`, `findings` and `summary` - _Optional String_
  - `component` - Exact returned current node key (Java: `module:package`) or intended group key (labels joined by `/`); findings use an exact node key on the requested page - _String_
  - `depth` - Levels below the start (1–64); default 1 for `current`, all levels when omitted for `intended` - _Integer_
  - `language` - `java`, `cs`, `js`, `ts` or `py`; current/intended/findings/summary only - _String_
  - `directiveId` - Directives only: full record, including description, by UUID; cannot be combined with paging - _String_
  - `category` - Findings only: `deviation`, `flaw` or `smell` - _Enum_
  - `type` - Findings only: `structuralDeviation`, `relationshipDeviation`, `assertionDeviation`, `tangle`, `oversizedComponent`, `weakTangle` or `splitResponsibility` - _Enum_
  - `from` / `to` - Current uses exact source/destination keys including descendants. Findings match exact relationship or assertion endpoints on this page. Supply both without `component` - _String_
  - `cursor` - Findings only: continuation from `nextCursor`; excludes filters, selectors and pagination - _String_
  - `pageIndex` - Directives, findings or current from/to queries; starts at 1, default 1 - _Integer_
  - `pageSize` - Current from/to: default/maximum 20; directives: default/maximum 50; findings: default/maximum 50, or 0 for count only - _Integer_

  Findings combine category, type and language filters before backend pagination. Assertion deviation details contain `assertionName`, `fromNodeKey`, `toNodeKey` and `dependencyCount`. Both deployments read the analyzed main branch. Unsupported rows are omitted with a `skippedFindings` count. A malformed known finding fails the read.

  A preview includes up to 10 files and 10 tangle node keys per finding. Component and endpoint selectors apply only to the requested page. The backend total includes all rows matching the backend filters.

  To read the rest of a finding, pass its `nextCursor` to `architecture_get` with `target: findings`, and any `projectKey` and `organization` arguments used for the listing. Omit selectors, pagination and filters. Append each chunk at its zero-based offsets until `nextCursor` is absent. Each chunk includes up to 100 entries per list and preserves order and duplicates.

  Each continuation rereads the original backend page with the caller's credentials and checks the complete finding against its fingerprint. Refresh the listing if the finding has changed or left that page. The JSON text in each MCP findings result is limited to 64 KiB in UTF-8. Long values reduce the number of entries per list. If the smallest response still exceeds the budget, the error identifies the public API request for the complete page. Use the Cloud regional API host or the configured Server URL and your existing credentials. The backend returns its full page on each call.

- **architecture_set** - Replace the whole intended model or create, update and delete explicit project directives. For intended models, start from an unfiltered `architecture_get` response. Use `dryRun: true` to review changes. Hidden when `SONARQUBE_READ_ONLY=true`. OAuth requires both read and write scopes.

  Intended reads and writes use the public `project-intended-architectures` API. Preview an empty complete model before applying its DELETE. Applying a clear requires the revision from `architecture_get` with `target: intended`; that revision covers the whole stored model even when the read is filtered. A bare empty array cannot authorize deletion.

  **Directives:** Supply a JSON object with optional `create`, `update` and `delete` arrays. Create records contain directive fields, update records contain `{id, changed fields}`, and delete records contain only `{id}`. Unspecified update fields and unmentioned directives are retained. Creation skips duplicate operations. Preview with `dryRun=true` and apply only after confirmation. The whole batch is validated before writing; conflicting IDs are rejected. Writes are individual, not atomic. A partial or uncertain failure reports confirmed IDs and stops without retry or rollback. Duplicate checks and preflight reads can race concurrent edits. Optional fields cannot be cleared with null; the API has no conditional writes.

  Directive previews return proposed creates, changed values in `before` and `after` maps for updates (including an explicit null for a previously unset field), and delete targets without stored descriptions. Apply responses return counts and confirmed IDs without repeating the preview or description payloads. Unchanged fields remain on the server; no client replacement is inferred from summaries. New descriptions in create/update previews are shown in full. This reduces repeated content, but does not impose a byte limit on inputs or results.

  To change one description, read its `directiveId` if needed, then pass `model: "{\"update\":[{\"id\":\"<directive UUID>\",\"description\":\"New description\"}]}"` with `target: "directives"` and `dryRun: true`. After confirmation, send the same change file with `dryRun: false`. Other fields and directives remain untouched.

  Directive fields: `type` (`REMOVE_EDGE`, `RENAME_NODE`, `MOVE_NODE`), `ecosystem`, `graphType` (`file_graph`, `namespace_graph`), `fromNodeKey`, `toNodeKey`; optional `graphPerspective` (defaults to `default_perspective`) and `description`. Creation sets origin to `sonarqube-mcp-server`; updates preserve the stored origin. Identity comparisons normalize equivalent default perspectives without rewriting supplied values. For `MOVE_NODE`, `toNodeKey` is an existing destination container; for `RENAME_NODE`, it is the new complete key.

  **Validation:** Preview checks that MCP can safely read and compare the supplied export, and reports the proposed changes without writing. The public Architecture API validates model rules when applying changes, including perspective uniqueness, labels, patterns, nesting and constraints. For example, constraints connect two siblings using exact group paths. An importing group can be an endpoint. Its descendants are excluded. Complete reads preserve stored values, including legacy models that the API may reject on write. A changed model is also checked against available discovery data: exact container patterns and skipped physical parents produce warnings, without rewriting patterns or moving groups. Failed or missing discovery is reported as unchecked. Exact leaf patterns and logical groupings remain valid.

  For physical models, read bounded current slices first and keep intermediate parents. For example, in a GCToolkit-style layout under `gctoolkit-parser`, nest `jvm` and `unified` inside `com.microsoft.gctoolkit.parser` and use `gctoolkit-parser:com.microsoft.gctoolkit.parser.**` for that subtree. Follow a single-child artifact chain to its branching point. Keep exact patterns for leaves and preserve discovery-binding patterns when moving or renaming groups. Do not infer physical structure from labels alone or replace user-requested logical groupings.

  **Data-loss limitations:** Omitted perspectives and groups are removed. Perspective labels, descriptions and imported pattern links are preserved when supplied in the exported model. Imported patterns remain references: keep any exported child groups unchanged or omit them; derived children are excluded from writes, and imported contents cannot be edited here. Partial views are rejected. An empty complete model deletes the stored intended resource after preview only when its exported revision is supplied. Supply the whole response to retain its revision check; concurrent edits can still race the check. Definite HTTP client rejections are relayed directly. An empty collection read after a failed DELETE response does not confirm deletion; the result reports that no model is visible and leaves the write unconfirmed. Uncertain writes return a recovery export when the desired state cannot be verified; no automatic rollback is attempted.

  Parameters:
  - `target` - `intended` or `directives` - _Required Enum_
  - `projectKey` - The project key - _Required String_ _(Ignored when `SONARQUBE_PROJECT_KEY` is defined)_
  - `organization` - SonarQube Cloud organization key when none is configured - _Optional String_
  - `model` - Intended: whole unfiltered response or `models` array. Directives: `{create: [...], update: [...], delete: [...]}`, with fields listed above - _Required String_
  - `dryRun` - `true` to preview, `false` to apply - _Required Boolean_
  - `revision` - Intended only: exported revision; defaults to the whole response's revision. Required when applying a clear; other bare arrays without it cannot detect changes since export - _String_
