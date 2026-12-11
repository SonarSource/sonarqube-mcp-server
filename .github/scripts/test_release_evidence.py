"""Unit tests for .github/scripts/release_evidence.py."""

import json
import subprocess
import unittest
from unittest.mock import patch

from release_evidence import availability_diff, notes_for_commits, pr_context, release_section

TEST_REPO = "example/product"
VALID_SHA = "a" * 40


def make_pr(number: int, title: str, body: str | None, repo: str = TEST_REPO, merged_at: str | None = "2026-12-08T00:00:00Z") -> dict:
    return {
        "number": number,
        "title": title,
        "body": body,
        "repository": {"nameWithOwner": repo},
        "mergedAt": merged_at,
    }


class ReleaseEvidenceTest(unittest.TestCase):
    def test_section_keeps_subheadings_and_stops_at_template_footer(self) -> None:
        body = "# Release Notes\n### Navigation\nC++ definitions.\n____\nUpdates the package pin."
        self.assertEqual(release_section(body), "### Navigation\nC++ definitions.")
        self.assertEqual(release_section("## Release Notes:\n- Search\n## Verification\npass"), "- Search")
        self.assertEqual(release_section("### Release Notes ###\n- Hover\n---"), "- Hover")

    def test_unfinished_or_absent_section_is_not_public_copy(self) -> None:
        for body in ("TODO: add release notes", "# Release Notes\n \n", "# Release Notes\nText <!-- TODO -->"):
            with self.subTest(body=body):
                self.assertEqual(release_section(body), "")

    def test_pr_context_strips_noise_comments_and_renovate_tables(self) -> None:
        body = (
            "Adds AU region support.\n"
            "<!-- Template guidance -->\n"
            "[ref]: https://example.test\n"
            "## Summary by Gitar\nBot repetition"
        )
        self.assertEqual(pr_context(body), "Adds AU region support.")
        renovate_body = "This PR contains the following updates:\n\n| Package | Change |"
        self.assertEqual(pr_context(renovate_body), "")

    @patch("release_evidence.subprocess.run")
    def test_merged_product_prs_include_curated_notes_and_report_unresolved_bumps(self, run) -> None:
        update = make_pr(7, "Bump CAG", "# Release Notes\nC++ definitions\n___\nPackage pin")
        missing = make_pr(8, "Update CAG to 1.2", "TODO: Add release notes")
        refresh = make_pr(9, "Refresh context augmentation binary after CLI updates", "Fixes broken installs")
        foreign = make_pr(7, "Bump CAG", "# Release Notes\nC++ definitions", repo="other/product")
        unmerged = make_pr(10, "Bump CAG", "# Release Notes\nDraft", merged_at=None)
        null_body = make_pr(11, "Small cleanup", None)
        data = {
            "c0": update,
            "c1": missing,
            "c2": refresh,
            "c3": {"associatedPullRequests": {"nodes": [None, foreign, update]}},
            "c4": unmerged,
            "c5": {"associatedPullRequests": {"nodes": None}},
            "c6": null_body,
        }
        run.return_value = subprocess.CompletedProcess([], 0, json.dumps({"data": {"repository": data}}), "")
        subjects = [
            "Bump CAG (#7)",
            "Update CAG (#8)",
            "Refresh after updates (#9)",
            "Unnumbered",
            "Bump CAG (#10)",
            "No PRs",
            "Small cleanup (#11)",
        ]
        commits = [{"subject": s, "sha": f"{i:040x}"} for i, s in enumerate(subjects)]

        notes, warnings = notes_for_commits(commits, TEST_REPO)

        self.assertEqual(notes.count("C++ definitions"), 1)
        self.assertIn("Fixes broken installs", notes)
        self.assertNotIn("Package pin", notes)
        self.assertEqual(len(warnings), 2)
        self.assertIn("/pull/8", warnings[0])
        self.assertIn("/commit/", warnings[1])

    @patch("release_evidence.subprocess.run")
    def test_lookup_failure_reports_single_batch_warning(self, run) -> None:
        run.return_value = subprocess.CompletedProcess([], 1, "", "HTTP 403 Forbidden")
        commits = [{"subject": "Bump CAG (#7)", "sha": VALID_SHA}]

        notes, warnings = notes_for_commits(commits, TEST_REPO)

        self.assertEqual(notes, "")
        self.assertEqual(len(warnings), 1)
        self.assertIn(VALID_SHA, warnings[0])

    @patch("release_evidence.subprocess.run")
    def test_availability_diff_validates_revisions_and_degrades_on_error(self, run) -> None:
        self.assertEqual(availability_diff(None, VALID_SHA), "")
        with self.assertRaises(ValueError):
            availability_diff("1.0.0.1", "--option")
        with self.assertRaises(ValueError):
            availability_diff("--option", VALID_SHA)

        run.return_value = subprocess.CompletedProcess([], 128, "", "fatal: bad revision")
        self.assertEqual(availability_diff("1.0.0.1", VALID_SHA), "")

        run.return_value = subprocess.CompletedProcess([], 0, "+Added AU region\n", "")
        self.assertEqual(availability_diff("1.0.0.1", VALID_SHA), "+Added AU region")
