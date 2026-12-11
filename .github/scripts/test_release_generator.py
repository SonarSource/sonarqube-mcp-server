"""Unit tests for .github/scripts/generate-release-notes.py."""

import importlib.util
import io
import json
from pathlib import Path
import unittest
from unittest.mock import patch

from release_evidence import ProductEvidence

SPEC = importlib.util.spec_from_file_location("generator", Path(__file__).with_name("generate-release-notes.py"))
generator = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(generator)

TEST_SHA = "b" * 40


class GeneratorTest(unittest.TestCase):
    @patch.dict(generator.environ, JIRA_USER="fixture", JIRA_TOKEN="fixture")
    def test_all_jira_keys_are_enriched_preserving_order(self) -> None:
        commits = [{"subject": f"MCP-{i + 1} change", "sha": f"{i:040x}"} for i in range(93)]
        with patch.object(generator, "fetch_jira_ticket", side_effect=lambda base, auth, key: {"key": key}):
            tickets = generator.fetch_jira_tickets(commits)
        self.assertEqual([t["key"] for t in tickets], [c["subject"].split()[0] for c in commits])

    def test_truncated_markdown_is_rejected_and_system_prompt_is_sent(self) -> None:
        payload = {"stop_reason": "max_tokens", "content": [{"type": "text", "text": "Partial note"}]}
        with patch.object(
            generator.urllib.request, "urlopen", return_value=io.BytesIO(json.dumps(payload).encode())
        ) as send:
            with self.assertRaisesRegex(RuntimeError, "truncated"):
                generator.call_anthropic("fixture", "test-model", "evidence")
        request = json.loads(send.call_args.args[0].data)
        self.assertEqual(request["system"], Path(__file__).with_name("release-notes-brief.md").read_text(encoding="utf-8"))
        self.assertEqual(request["messages"], [{"role": "user", "content": "evidence"}])

    def test_build_prompt_uses_short_shas_delimiters_and_explicit_owner_notes(self) -> None:
        commits = [{"subject": "MCP-10 Add AU region (#12)", "sha": TEST_SHA}]
        evidence = ProductEvidence(
            pull_requests="#12 Add AU region\nSupports AU SonarQube Cloud.",
            availability="+AU region URL",
            warnings=("Check CAG update",),
        )
        prompt = generator.build_prompt("1.35.0.6000", commits, [], evidence, owner_notes="Cloud AU now live.")

        self.assertIn("# SonarQube MCP Server v1.35.0", prompt)
        self.assertIn(f"({TEST_SHA[:7]})", prompt)
        self.assertNotIn(TEST_SHA, prompt)
        self.assertIn("<availability_diff>\n+AU region URL\n</availability_diff>", prompt)
        self.assertIn("<pull_requests>\n#12 Add AU region", prompt)
        self.assertIn("<unresolved_evidence>", prompt)
        self.assertIn("<release_owner_context>\nCloud AU now live.\n</release_owner_context>", prompt)

    def test_resolve_upper_bound_rejects_option_like_tag_and_returns_verified_sha(self) -> None:
        with patch.object(generator, "try_run_cmd", return_value=TEST_SHA) as run_cmd:
            ref, sha = generator.resolve_upper_bound("--upload-pack=evil")
        self.assertEqual((ref, sha), ("HEAD", TEST_SHA))
        run_cmd.assert_called_once_with(["git", "rev-parse", "--verify", "--quiet", "HEAD"])

    def test_format_review_summary_lists_changelog_and_warnings(self) -> None:
        summary = generator.format_review_summary("https://github.com/org/repo/compare/1.0...2.0", ("Warn A", "Warn B"))
        self.assertEqual(
            summary,
            "- [Full changelog](https://github.com/org/repo/compare/1.0...2.0)\n- Warn A\n- Warn B\n",
        )

    def test_resolve_output_path_rejects_traversal_outside_cwd(self) -> None:
        resolved = generator._resolve_output_path("release-notes.md")
        self.assertEqual(resolved, Path.cwd().resolve() / "release-notes.md")
        with self.assertRaises(ValueError):
            generator._resolve_output_path("../escape.md")
