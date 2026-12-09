#!/usr/bin/env python3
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

import json
import os
import re
import sys
from collections import Counter
from pathlib import Path


# These tests exercise fixture helpers locally and do not start SonarQube Server.
FIXTURE_TESTS = {"ServerAnalysisDiagnosticsITest", "ServerProjectGitITest"}
SUITE_PREFIXES = {"cloud": "Staging", "server": "Server"}
SUITE_PACKAGE = "org.sonarsource.sonarqube.mcp.its"


def source_layout_errors(test_root, sources):
    # The workflow selects suites by their fully qualified class names in this package.
    package_dir = test_root.joinpath(*SUITE_PACKAGE.split("."))
    package_declaration = re.compile(rf"^\s*package\s+{re.escape(SUITE_PACKAGE)}\s*;", re.MULTILINE)
    return [
        f"Place {source.relative_to(test_root)} in the {SUITE_PACKAGE} package and directory."
        for source in sorted(sources)
        if source.stem.startswith(tuple(SUITE_PREFIXES.values()))
        and (source.parent != package_dir or not package_declaration.search(source.read_text(encoding="utf-8")))
    ]


def assignment_errors(groups, test_classes):
    errors = []
    assignments = {suite: Counter() for suite in SUITE_PREFIXES}
    if sum(group["suite"] == "transport" for group in groups) != 1:
        errors.append("Keep exactly one transport group in the matrix.")

    for group in groups:
        suite = group["suite"]
        if suite == "transport":
            continue
        if suite not in assignments:
            errors.append(f"Group {group['name']} uses unknown suite {suite}.")
            continue
        common_classes = group.get("test_classes", [])
        if not common_classes:
            errors.append(f"Assign at least one class to test_classes in {group['name']}.")
        assignments[suite].update(common_classes)
        if suite == "server":
            assignments[suite].update(group.get("min_version_test_classes", []))
            assignments[suite].update(group.get("dev_version_test_classes", []))

    for suite, prefix in SUITE_PREFIXES.items():
        expected = {name for name in test_classes if name.startswith(prefix)} - FIXTURE_TESTS
        assigned = assignments[suite]
        if missing := sorted(expected - assigned.keys()):
            errors.append(f"Assign {', '.join(missing)} to a {suite} group.")
        if unexpected := sorted(assigned.keys() - expected):
            errors.append(f"Remove unexpected {suite} assignments for {', '.join(unexpected)}.")
        if duplicates := sorted(name for name, count in assigned.items() if count > 1):
            errors.append(f"Assign {', '.join(duplicates)} only once in the {suite} groups.")
    return errors


def main():
    root = Path(__file__).resolve().parents[2]
    matrix = json.loads((root / ".github/e2e-matrix.json").read_text(encoding="utf-8"))
    test_root = root / "its/src/test/java"
    sources = list(test_root.rglob("*ITest.java"))
    errors = source_layout_errors(test_root, sources)
    errors.extend(assignment_errors(matrix["include"], {path.stem for path in sources}))
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1

    if output := os.getenv("GITHUB_OUTPUT"):
        with Path(output).open("a", encoding="utf-8") as output_file:
            output_file.write(f"matrix={json.dumps(matrix, separators=(',', ':'))}\n")
    print("E2E suite assignments match the CI matrix.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
