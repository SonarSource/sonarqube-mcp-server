# SonarQube MCP Server
# Copyright (C) SonarSource
# mailto:info AT sonarsource DOT com
#
# This program is free software; you can redistribute it and/or
# modify it under the terms of the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
# See the Sonar Source-Available License for more details.
#
# You should have received a copy of the Sonar Source-Available License
# along with this program; if not, see https://sonarsource.com/license/ssal/

import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from validate_e2e_matrix import SUITE_PACKAGE, assignment_errors, source_layout_errors


class TestE2EMatrix(unittest.TestCase):
    def setUp(self):
        self.groups = [
            {"name": "Transport", "suite": "transport"},
            {"name": "Cloud", "suite": "cloud", "test_classes": ["StagingProjectITest"]},
            {
                "name": "Server",
                "suite": "server",
                "test_classes": ["ServerProjectITest"],
                "min_version_test_classes": ["ServerVortexAvailabilityITest"],
                "dev_version_test_classes": ["ServerArchitectureFindingsITest"],
            },
        ]
        self.test_classes = {
            "HttpTransportITest", "StagingProjectITest", "ServerProjectITest",
            "ServerVortexAvailabilityITest", "ServerArchitectureFindingsITest",
            "ServerAnalysisDiagnosticsITest", "ServerProjectGitITest",
        }

    def test_accepts_version_specific_assignments(self):
        self.assertEqual(assignment_errors(self.groups, self.test_classes), [])

    def test_rejects_unassigned_suites(self):
        self.test_classes.update({"StagingNewITest", "ServerNewITest"})
        self.assertEqual(assignment_errors(self.groups, self.test_classes), [
            "Assign StagingNewITest to a cloud group.",
            "Assign ServerNewITest to a server group.",
        ])

    def test_rejects_duplicate_server_assignments(self):
        self.groups[2]["dev_version_test_classes"].append("ServerProjectITest")
        self.assertEqual(assignment_errors(self.groups, self.test_classes), [
            "Assign ServerProjectITest only once in the server groups.",
        ])

    def test_rejects_removed_or_misplaced_suites(self):
        self.groups[1]["test_classes"].extend(["StagingRemovedITest", "ServerProjectITest"])
        self.assertEqual(assignment_errors(self.groups, self.test_classes), [
            "Remove unexpected cloud assignments for ServerProjectITest, StagingRemovedITest.",
        ])

    def test_requires_the_transport_group(self):
        self.assertEqual(assignment_errors(self.groups[1:], self.test_classes), [
            "Keep exactly one transport group in the matrix.",
        ])

    def test_rejects_cloud_and_server_suites_outside_the_selected_package(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            package_dir = root.joinpath(*SUITE_PACKAGE.split("."))
            nested_dir = package_dir / "nested"
            nested_dir.mkdir(parents=True)
            normal = package_dir / "StagingProjectITest.java"
            nested = nested_dir / normal.name
            wrong_package = package_dir / "ServerProjectITest.java"
            normal.write_text(f"package {SUITE_PACKAGE};\n", encoding="utf-8")
            for source in (nested, wrong_package):
                source.write_text(f"package {SUITE_PACKAGE}.nested;\n", encoding="utf-8")
            self.assertCountEqual(source_layout_errors(root, [normal, nested, wrong_package]), [
                f"Place {wrong_package.relative_to(root)} in the {SUITE_PACKAGE} package and directory.",
                f"Place {nested.relative_to(root)} in the {SUITE_PACKAGE} package and directory.",
            ])
