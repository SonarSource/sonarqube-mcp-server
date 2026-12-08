"""Collect product evidence from the release range for the notes editor."""

import json
import os
import re
import subprocess
import sys
from pathlib import Path

CAG_UPDATE = re.compile(
    r"\b(?:bump(?:ed)?|updat(?:e|ed)|upgrad(?:e|ed))\s+(?:the\s+)?(?:bundled\s+)?"
    r"(?:CAG|(?:sonar[- ])?context[- ]augmentation)\b|"
    r"\b(?:CAG|(?:sonar[- ])?context[- ]augmentation)\s+(?:version\s+)?(?:to\s+|→\s*)?v?\d+\.\d+", re.I,
)


def release_section(body):
    heading = re.search(r"^(#{1,6})[ \t]+release notes[ \t]*:?[ \t]*#*[ \t]*$", body, re.I | re.M)
    if not heading:
        return ""
    boundary = rf"^(?:#{{1,{len(heading[1])}}}[ \t]+|[ \t]*(?:-{{3,}}|_{{3,}}|\*{{3,}})[ \t]*$)"
    section = re.split(boundary, body[heading.end():], maxsplit=1, flags=re.M)[0].strip()
    if re.search(r"\b(?:TODO|TBD)\b", section, re.I):
        return ""
    return re.sub(r"<!--.*?-->", "", section, flags=re.S).strip()


def pr_context(body):
    # Bot summaries and test logs frequently repeat changes in less precise language.
    prose = re.split(r"^#{1,6}\s+(?:validation|verification|testing|test plan|summary by gitar)\b", body,
                     maxsplit=1, flags=re.I | re.M)[0]
    return re.sub(r"^\[[^\]]+\]:.*$", "", prose, flags=re.M).strip()[:1600]


def lookup_prs(batch, repo):
    owner, name = repo.split("/")
    fields = "number title body mergedAt repository{nameWithOwner}"
    selections = []
    for i, commit in enumerate(batch):
        number = re.search(r"\(#(\d+)\)\s*$", commit["subject"])
        if number:
            lookup = "pullRequest(number:%s){%s}" % (number[1], fields)
        else:
            lookup = "object(expression:%s){... on Commit{associatedPullRequests(first:10){nodes{%s}}}}" % (
                json.dumps(commit["sha"]), fields)
        selections.append(f"c{i}:{lookup}")
    query = "query($owner:String!,$name:String!){repository(owner:$owner,name:$name){" + " ".join(selections) + "}}"
    try:
        result = subprocess.run(["gh", "api", "graphql", "-f", "query=" + query, "-f", "owner=" + owner,
                                 "-f", "name=" + name], capture_output=True, text=True, timeout=60)
        return (json.loads(result.stdout).get("data") or {}).get("repository") or {}
    except (OSError, ValueError, subprocess.TimeoutExpired):
        return {}


def notes_for_commits(commits, repo):
    notes, warnings, seen = [], [], set()
    for start in range(0, len(commits), 20):
        batch = commits[start:start + 20]
        data = lookup_prs(batch, repo)
        if not data:
            warnings.append(f"PR descriptions unavailable for the batch starting at commit {batch[0]['sha']}.")
        for i, commit in enumerate(batch):
            item = data.get(f"c{i}") or {}
            prs = [item] if "number" in item else (item.get("associatedPullRequests") or {}).get("nodes", [])
            prs = [pr for pr in prs if pr["mergedAt"] and pr["repository"]["nameWithOwner"].lower() == repo.lower()]
            if not prs and CAG_UPDATE.search(commit["subject"]):
                warnings.append(f"Check the Context Augmentation update in https://github.com/{repo}/commit/{commit['sha']}.")
            for pr in prs:
                number = pr["number"]
                if number in seen:
                    continue
                seen.add(number)
                title = pr["title"] + " " + commit["subject"]
                body = pr["body"].replace("\r\n", "\n")
                if CAG_UPDATE.search(title):
                    excerpt = release_section(body)
                    if not excerpt:
                        warnings.append(f"Fill in the product-specific Release Notes for https://github.com/{repo}/pull/{number}.")
                else:
                    excerpt = pr_context(body)
                if excerpt:
                    notes.append(f"#{number} {pr['title']}\n{excerpt}")
    return "\n\n".join(notes), warnings


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def availability(upper, previous):
    if not previous:
        return ""
    return git("diff", "--no-color", "--unified=2", previous, upper, "--", "README.md", "docs/architecture.md")[:24000]


def collect(commits, upper, previous):
    repo = os.environ.get("GITHUB_REPOSITORY") or "SonarSource/sonarqube-mcp-server"
    end = git("rev-parse", "--verify", f"{upper}^{{commit}}")
    base = f"https://github.com/{repo}"
    changelog = f"{base}/compare/{previous}...{end}" if previous else f"{base}/commits/{end}"
    notes, warnings = notes_for_commits(commits, repo)
    review = "\n".join([f"[Full changelog]({changelog})", *(f"- {w}" for w in warnings)])
    if review_file := os.environ.get("RELEASE_NOTES_REVIEW_FILE"):
        Path(review_file).write_text(review + "\n", encoding="utf-8")
    for warning in warnings:
        print(warning, file=sys.stderr)
    if warnings:
        notes += "\n\nUnresolved evidence for the release owner (omit these claims):\n" + "\n".join(warnings)
    return {"pullRequests": notes, "availability": availability(upper, previous), "changelog": changelog}
