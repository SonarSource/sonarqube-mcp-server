import json
import subprocess
import unittest
from unittest.mock import patch

from release_evidence import notes_for_commits, release_section


class ReleaseEvidenceTest(unittest.TestCase):
    def test_section_keeps_subheadings_and_stops_at_template_footer(self):
        body = "# Release Notes\n### Navigation\nC++ definitions.\n____\nUpdates the package pin."
        self.assertEqual(release_section(body), "### Navigation\nC++ definitions.")
        self.assertEqual(release_section("## Release Notes\n- Search\n## Verification\npass"), "- Search")

    def test_unfinished_or_absent_section_is_not_public_copy(self):
        for body in ("TODO: add release notes", "# Release Notes\n \n", "# Release Notes\nText <!-- TODO -->"):
            with self.subTest(body=body):
                self.assertEqual(release_section(body), "")

    @patch("release_evidence.subprocess.run")
    def test_merged_product_prs_include_curated_notes_and_report_unresolved_bumps(self, run):
        repo = "example/product"
        def pr(n, title, body):
            return dict(number=n, title=title, body=body, repository={"nameWithOwner": repo}, mergedAt="today")
        update = pr(7, "Bump CAG", "# Release Notes\nC++ definitions\n___\nPackage pin")
        missing = pr(8, "Update CAG to 1.2", "TODO: Add release notes")
        refresh = pr(9, "Refresh the context augmentation binary after CLI updates", "Fixes broken installs")
        foreign = dict(update, repository={"nameWithOwner": "other/product"})
        data = {"c0": update, "c1": missing, "c2": refresh,
                "c3": {"associatedPullRequests": {"nodes": [foreign, update]}}, "c4": dict(update, mergedAt=None)}
        run.return_value = subprocess.CompletedProcess([], 0, json.dumps({"data": {"repository": data}}))
        subjects = ["Bump CAG (#7)", "Update CAG (#8)", "Refresh after updates (#9)", "Unnumbered", "Bump CAG (#10)"]
        commits = [dict(subject=s, sha=f"{i:040x}") for i, s in enumerate(subjects)]
        notes, warnings = notes_for_commits(commits, repo)
        self.assertEqual(notes.count("C++ definitions"), 1)
        self.assertIn("Fixes broken installs", notes)
        self.assertNotIn("Package pin", notes)
        self.assertEqual(len(warnings), 2)
        self.assertIn("/pull/8", warnings[0])
        self.assertIn("/commit/", warnings[1])
