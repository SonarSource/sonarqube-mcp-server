import importlib.util
import io
import json
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("generator", Path(__file__).with_name("generate-release-notes.py"))
generator = importlib.util.module_from_spec(spec)
spec.loader.exec_module(generator)


class GeneratorTest(unittest.TestCase):
    @patch.dict(generator.environ, JIRA_USER="fixture", JIRA_TOKEN="fixture")
    def test_all_jira_keys_are_enriched(self):
        commits = [{"subject": f"MCP-{i + 1} change"} for i in range(93)]
        with patch.object(generator, "fetch_jira_ticket", side_effect=lambda base, auth, key: {"key": key}):
            tickets = generator.fetch_jira_tickets(commits)
        self.assertEqual([t["key"] for t in tickets], [c["subject"].split()[0] for c in commits])

    def test_truncated_markdown_is_rejected(self):
        payload = {"stop_reason": "max_tokens", "content": [{"type": "text", "text": "Partial note"}]}
        with patch.object(generator.urllib.request, "urlopen", return_value=io.BytesIO(json.dumps(payload).encode())) as send:
            with self.assertRaisesRegex(RuntimeError, "truncated"):
                generator.call_anthropic("fixture", "test-model", "evidence")
        request = json.loads(send.call_args.args[0].data)
        self.assertEqual(request["system"], Path(__file__).with_name("release-notes-brief.md").read_text(encoding="utf-8"))
        self.assertEqual(request["messages"], [{"role": "user", "content": "evidence"}])
