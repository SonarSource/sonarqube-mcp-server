import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

DRAFT_SCRIPT = Path(__file__).with_name("release-draft.sh").resolve()
FAKE_GH = """#!/bin/sh
set -eu
case "$1 $2" in
  "api --paginate") cat releases.json ;;
  "release create") cp release-notes.md created.md; echo 'https://github.test/draft' ;;
  "release edit") cp reviewed-release-notes.md published.md ;;
  "api -X") echo "$4" > deleted ;;
  *) exit 2 ;;
esac
"""


class DraftWorkflowTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        gh = self.root / "gh"
        gh.write_text(FAKE_GH)
        gh.chmod(0o755)
        self.env = dict(os.environ, PATH=f"{self.root}:{os.environ['PATH']}", GH_REPO="org/product",
                        VERSION="1.2.3", BRANCH="master", GITHUB_OUTPUT=str(self.root / "output"),
                        RELEASED_VERSION="1.2.3.456", DRAFT_ID="42", REVIEWED="true")

    def release(self, body, draft=True, release_id=42):
        release = dict(id=release_id, tag_name="1.2.3", draft=draft, body=body, html_url="https://github.test/draft")
        (self.root / "releases.json").write_text(json.dumps([[release]]))

    def action(self, operation, **extras):
        return subprocess.run(["bash", str(DRAFT_SCRIPT), operation], cwd=self.root, env=self.env | extras,
                              capture_output=True, text=True).returncode

    def test_failed_generation_can_be_replaced_manually_and_published(self):
        pending = "Release notes pending. Generation failed — please write them manually before running full-release.yml."
        (self.root / "release-notes.md").write_text(pending)
        (self.root / "releases.json").write_text("[[]]")
        self.assertEqual(self.action("prepare"), 0)
        self.assertEqual((self.root / "created.md").read_text(), pending)
        for body in (" \n\t", pending):
            self.release(body)
            self.assertNotEqual(self.action("review"), 0)
        reviewed = "Handwritten notes\n\n- A new flag\n"
        self.release(reviewed)
        self.assertNotEqual(self.action("review", REVIEWED="false"), 0)
        self.assertEqual(self.action("review"), 0)
        self.assertEqual((self.root / "reviewed-release-notes.md").read_text(), reviewed)
        self.assertEqual(self.action("publish"), 0)
        self.assertEqual((self.root / "published.md").read_text(), reviewed)
        self.assertEqual((self.root / "deleted").read_text().strip(), "repos/org/product/releases/42")

    def test_rerun_preserves_edits_and_publication_uses_the_snapshot(self):
        self.release("Release owner edits")
        (self.root / "release-notes.md").write_text("New candidate")
        self.assertEqual(self.action("prepare"), 0)
        self.assertFalse((self.root / "created.md").exists())
        self.assertIn("draft-url=https://github.test/draft", (self.root / "output").read_text())
        self.assertEqual(self.action("review"), 0)
        for draft, body, release_id in [(True, "Later edits", 42), (False, "Release owner edits", 42),
                                         (True, "Release owner edits", 99)]:
            self.release(body, draft, release_id)
            self.assertEqual(self.action("publish"), 0)
            self.assertEqual((self.root / "published.md").read_text(), "Release owner edits")
            self.assertFalse((self.root / "deleted").exists())

    def test_missing_published_and_unreachable_releases_do_not_pass_review(self):
        (self.root / "releases.json").write_text("[[]]")
        self.assertNotEqual(self.action("review"), 0)
        self.release("A public release", draft=False)
        self.assertNotEqual(self.action("prepare"), 0)
        self.assertNotEqual(self.action("review"), 0)
        (self.root / "releases.json").unlink()
        self.assertNotEqual(self.action("prepare"), 0)
