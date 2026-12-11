"""Unit tests for .github/scripts/release-draft.sh."""

import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

DRAFT_SCRIPT = Path(__file__).with_name("release-draft.sh").resolve()
DRAFT_URL = "https://github.test/draft"
OWNER_EDITS = "Release owner edits"
RELEASE_NOTES_FILE = "release-notes.md"
RELEASES_FILE = "releases.json"
DRAFT_FILE = "draft.json"
CREATED_FILE = "created.md"
PATCHED_FILE = "patched.json"
PUBLISHED_FILE = "published.md"
DELETED_FILE = "deleted"
OUTPUT_FILE = "output"

FAKE_GH = f"""#!/bin/sh
set -eu
case "$1 $2" in
  "api --paginate")
    cat {RELEASES_FILE}
    ;;
  "api -X")
    if [ "$3" = "PATCH" ]; then
      cat > {PATCHED_FILE}
      printf '%s\\n' "$4" > patched_path
    else
      printf '%s\\n' "$4" > {DELETED_FILE}
    fi
    ;;
  "api repos/"*)
    if [ -f {DRAFT_FILE} ]; then
      cat {DRAFT_FILE}
    else
      echo "HTTP 404: Not Found" >&2
      exit 1
    fi
    ;;
  "release create")
    cp {RELEASE_NOTES_FILE} {CREATED_FILE}
    echo '{DRAFT_URL}'
    ;;
  "release edit")
    cp reviewed-release-notes.md {PUBLISHED_FILE}
    ;;
  *)
    exit 2
    ;;
esac
"""


class DraftWorkflowTest(unittest.TestCase):
    def setUp(self) -> None:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        gh = self.root / "gh"
        gh.write_text(FAKE_GH, encoding="utf-8")
        gh.chmod(0o755)
        self.env = dict(
            os.environ,
            PATH=f"{self.root}:{os.environ['PATH']}",
            GH_REPO="org/product",
            VERSION="1.2.3",
            BRANCH="master",
            GITHUB_OUTPUT=str(self.root / OUTPUT_FILE),
            RELEASED_VERSION="1.2.3.456",
            DRAFT_ID="42",
            REVIEWED="true",
        )

    def write_release(self, body: str, draft: bool = True, release_id: int = 42) -> None:
        record = {
            "id": release_id,
            "tag_name": "1.2.3",
            "draft": draft,
            "body": body,
            "html_url": DRAFT_URL,
        }
        (self.root / RELEASES_FILE).write_text(json.dumps([[record]]), encoding="utf-8")
        (self.root / DRAFT_FILE).write_text(json.dumps(record), encoding="utf-8")

    def run_action(self, operation: str, **extras: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["bash", str(DRAFT_SCRIPT), operation],
            cwd=self.root,
            env=self.env | extras,
            capture_output=True,
            text=True,
        )

    def test_placeholder_draft_is_replaced_on_successful_rerun_and_published(self) -> None:
        placeholder_run = self.run_action("placeholder")
        self.assertEqual(placeholder_run.returncode, 0)
        pending = placeholder_run.stdout

        (self.root / RELEASE_NOTES_FILE).write_text(pending, encoding="utf-8")
        (self.root / RELEASES_FILE).write_text("[[]]", encoding="utf-8")
        self.assertEqual(self.run_action("prepare").returncode, 0)
        self.assertEqual((self.root / CREATED_FILE).read_text(encoding="utf-8"), pending)
        self.assertIn("draft-status=created", (self.root / OUTPUT_FILE).read_text(encoding="utf-8"))

        for bad_body in (" \n\t", pending):
            self.write_release(bad_body)
            self.assertNotEqual(self.run_action("review").returncode, 0)

        fresh = "Fresh generated notes\n\n- Added a feature\n"
        (self.root / RELEASE_NOTES_FILE).write_text(fresh, encoding="utf-8")
        (self.root / OUTPUT_FILE).write_text("", encoding="utf-8")
        self.assertEqual(self.run_action("prepare").returncode, 0)
        self.assertEqual(json.loads((self.root / PATCHED_FILE).read_text(encoding="utf-8")), {"body": fresh})
        self.assertEqual((self.root / "patched_path").read_text(encoding="utf-8").strip(), "repos/org/product/releases/42")
        self.assertIn("draft-status=updated", (self.root / OUTPUT_FILE).read_text(encoding="utf-8"))

        self.write_release(fresh)
        self.assertNotEqual(self.run_action("review", REVIEWED="false").returncode, 0)
        self.assertEqual(self.run_action("review").returncode, 0)
        self.assertEqual((self.root / "reviewed-release-notes.md").read_text(encoding="utf-8"), fresh)

        self.assertEqual(self.run_action("publish").returncode, 0)
        self.assertEqual((self.root / PUBLISHED_FILE).read_text(encoding="utf-8"), fresh)
        self.assertEqual((self.root / DELETED_FILE).read_text(encoding="utf-8").strip(), "repos/org/product/releases/42")

    def test_rerun_with_placeholder_does_not_patch_existing_placeholder(self) -> None:
        pending = self.run_action("placeholder").stdout
        self.write_release(pending)
        (self.root / RELEASE_NOTES_FILE).write_text(pending, encoding="utf-8")

        self.assertEqual(self.run_action("prepare").returncode, 0)
        self.assertFalse((self.root / PATCHED_FILE).exists())
        self.assertIn("draft-status=kept", (self.root / OUTPUT_FILE).read_text(encoding="utf-8"))

    def test_rerun_preserves_owner_edits_and_publish_protects_post_review_changes(self) -> None:
        self.write_release(OWNER_EDITS)
        (self.root / RELEASE_NOTES_FILE).write_text("New candidate", encoding="utf-8")
        self.assertEqual(self.run_action("prepare").returncode, 0)
        self.assertFalse((self.root / CREATED_FILE).exists())
        self.assertFalse((self.root / PATCHED_FILE).exists())
        output_text = (self.root / OUTPUT_FILE).read_text(encoding="utf-8")
        self.assertIn(f"draft-url={DRAFT_URL}", output_text)
        self.assertIn("draft-status=kept", output_text)

        self.assertEqual(self.run_action("review").returncode, 0)

        # Post-review edit: publish snapshot, keep draft, emit warning.
        self.write_release("Later edits", draft=True)
        modified_publish = self.run_action("publish")
        self.assertEqual(modified_publish.returncode, 0)
        self.assertEqual((self.root / PUBLISHED_FILE).read_text(encoding="utf-8"), OWNER_EDITS)
        self.assertFalse((self.root / DELETED_FILE).exists())
        self.assertIn("::warning::", modified_publish.stdout)

        # Draft promoted in place: publish snapshot, do not delete.
        self.write_release(OWNER_EDITS, draft=False)
        promoted_publish = self.run_action("publish")
        self.assertEqual(promoted_publish.returncode, 0)
        self.assertFalse((self.root / DELETED_FILE).exists())

        # Draft already deleted (404): publish snapshot succeeds with warning.
        (self.root / DRAFT_FILE).unlink()
        missing_draft_publish = self.run_action("publish")
        self.assertEqual(missing_draft_publish.returncode, 0)
        self.assertIn("::warning::", missing_draft_publish.stdout)

    def test_missing_published_invalid_id_and_unreachable_releases_fail(self) -> None:
        (self.root / RELEASES_FILE).write_text("[[]]", encoding="utf-8")
        self.assertNotEqual(self.run_action("review").returncode, 0)

        self.write_release("A public release", draft=False)
        self.assertNotEqual(self.run_action("prepare").returncode, 0)
        self.assertNotEqual(self.run_action("review").returncode, 0)

        self.assertNotEqual(self.run_action("publish", DRAFT_ID="not-a-number").returncode, 0)

        (self.root / RELEASES_FILE).unlink()
        self.assertNotEqual(self.run_action("prepare").returncode, 0)
