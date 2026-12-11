#!/usr/bin/env python3
# SonarQube MCP Server
# Copyright (C) SonarSource SA
# mailto:info AT sonarsource DOT com
#
# This program is free software; you can redistribute it and/or
# modify it under the terms of the GNU Lesser General Public
# License as published by the Free Software Foundation; either
# version 3 of the License, or (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
# Lesser General Public License for more details.
#
# You should have received a copy of the GNU Lesser General Public License
# along with this program; if not, write to the Free Software Foundation,
# Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.

"""
Build-time script: generate GitHub release notes for the SonarQube MCP Server
via the Anthropic API. Driven by the `prepare-release-notes` job in
.github/workflows/prepare-release-notes.yml.

Can also be run locally for preview (no API call):

    python3 .github/scripts/generate-release-notes.py --tag 1.19.0 --dry-run

In CI (RELEASED_VERSION + CLAUDE_CODE_API_KEY set):

    python3 .github/scripts/generate-release-notes.py --out release-notes.md

The script:
1. Resolves the release commit SHA and previous release tag from git.
2. Collects commit subjects in the release range.
3. Enriches commits with Jira tickets, merged product PRs, and documentation diffs.
4. Sends the editorial brief and evidence to the Anthropic Messages API and writes Markdown.

No third-party dependencies required — uses Python stdlib only.
"""

import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
import json
from os import environ
from pathlib import Path
import re
import subprocess
import sys
import urllib.error
import urllib.request

from release_evidence import ProductEvidence, collect

ANTHROPIC_API_URL = "https://api.anthropic.com/v1/messages"
ANTHROPIC_API_VERSION = "2023-06-01"
DEFAULT_MODEL = "claude-sonnet-5-5"
DEFAULT_GITHUB_REPO = "SonarSource/sonarqube-mcp-server"
EDITORIAL_BRIEF = Path(__file__).with_name("release-notes-brief.md").read_text(encoding="utf-8")
# Adaptive thinking and the final Markdown share this limit.
MAX_TOKENS = 8192
ERROR_BODY_PREVIEW_CHARS = 500
JIRA_ERROR_BODY_PREVIEW_CHARS = 200

# MAJOR.MINOR.PATCH — number of segments we keep for the user-facing short version.
SHORT_VERSION_SEGMENT_COUNT = 3
SHORT_SHA_LENGTH = 7

# MAJOR.MINOR.PATCH.BUILD — our release tag format.
RELEASE_TAG_GLOB = "[0-9]*.[0-9]*.[0-9]*.[0-9]*"
COMMIT_SHA_REGEX = re.compile(r"^[0-9a-f]{40}$")
SAFE_GIT_REF_REGEX = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/+-]*$")

# Commit subjects that carry no user-facing value.
COMMIT_NOISE_PATTERNS: list[re.Pattern[str]] = [
    re.compile(r"^Prepare next development iteration\b", re.IGNORECASE),
    re.compile(r"^Bump (?:project )?version\b", re.IGNORECASE),
    re.compile(r"^Prepare release\b", re.IGNORECASE),
    re.compile(r"^\[Release]", re.IGNORECASE),
]

# JIRA enrichment — issue keys look like `MCP-123`, `CODEFIX-456`, etc.
JIRA_KEY_REGEX = re.compile(r"\b[A-Z][A-Z0-9]+-\d+\b")
JIRA_DEFAULT_BASE_URL = "https://sonarsource.atlassian.net"
JIRA_MAX_WORKERS = 10
JIRA_DESCRIPTION_MAX_CHARS = 800


@dataclass(frozen=True)
class ReleaseRange:
    released_version: str
    short_version: str
    upper_ref: str
    commit_sha: str
    previous_tag: str | None
    repo: str
    changelog_url: str


# ---------------------------------------------------------------------------
# CLI argument parsing
# ---------------------------------------------------------------------------

def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate GitHub release notes for the SonarQube MCP Server.",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="\n".join([
            "Environment variables:",
            "  RELEASED_VERSION          Release version (e.g. 1.19.0). Required without --tag.",
            "  CLAUDE_CODE_API_KEY       Anthropic API key. Required unless --dry-run is set.",
            "  ANTHROPIC_MODEL           Override the model (default: " + DEFAULT_MODEL + ").",
            "  GITHUB_REPOSITORY         Owner/repo slug (default: " + DEFAULT_GITHUB_REPO + ").",
            "  GH_TOKEN                  Forwarded to `gh`; set by GitHub Actions.",
            "  RELEASE_OWNER_NOTES       Optional release-owner context included in the prompt.",
            "  RELEASE_NOTES_REVIEW_FILE Optional file path for the operator review summary.",
            "  JIRA_USER                 JIRA account email for ticket context (optional).",
            "  JIRA_TOKEN                JIRA API token paired with JIRA_USER (optional).",
            "  JIRA_BASE_URL             Override the JIRA base URL (default: " + JIRA_DEFAULT_BASE_URL + ").",
        ]),
    )
    parser.add_argument("--out", metavar="FILE", help="Write generated Markdown to this file.")
    parser.add_argument("--tag", metavar="TAG", help="Released version tag (overrides RELEASED_VERSION env).")
    parser.add_argument("--dry-run", action="store_true", help="Print the prompt without calling the Anthropic API.")
    return parser.parse_args()


# ---------------------------------------------------------------------------
# Git helpers
# ---------------------------------------------------------------------------

def try_run_cmd(cmd: list[str]) -> str:
    try:
        result = subprocess.run(cmd, capture_output=True, text=True)
        return result.stdout.strip() if result.returncode == 0 else ""
    except Exception:
        return ""


def short_version(tag: str) -> str:
    parts = tag.split(".")
    return ".".join(parts[:SHORT_VERSION_SEGMENT_COUNT]) if len(parts) >= SHORT_VERSION_SEGMENT_COUNT else tag


def resolve_upper_bound(tag: str) -> tuple[str, str]:
    """Return (git_ref, commit_sha) for the tag if it already exists in git, otherwise HEAD."""
    if SAFE_GIT_REF_REGEX.fullmatch(tag):
        resolved = try_run_cmd(["git", "rev-parse", "--verify", "--quiet", "--end-of-options", f"{tag}^{{commit}}"])
        if COMMIT_SHA_REGEX.fullmatch(resolved):
            return tag, resolved
    print(
        f'Tag "{tag}" not found in local git; using HEAD as upper bound (pre-release mode).',
        file=sys.stderr,
    )
    head_sha = try_run_cmd(["git", "rev-parse", "--verify", "--quiet", "HEAD"])
    if not COMMIT_SHA_REGEX.fullmatch(head_sha):
        raise RuntimeError("Could not resolve HEAD commit SHA from local git repository.")
    return "HEAD", head_sha


def resolve_previous_tag(commit_sha: str) -> str | None:
    prev = try_run_cmd([
        "git", "describe", "--tags", "--abbrev=0",
        f"--match={RELEASE_TAG_GLOB}", f"{commit_sha}^",
    ])
    return prev or None


def resolve_release_range(released_version: str, repo: str) -> ReleaseRange:
    upper_ref, commit_sha = resolve_upper_bound(released_version)
    previous_tag = resolve_previous_tag(commit_sha)
    base = f"https://github.com/{repo}"
    changelog_url = f"{base}/compare/{previous_tag}...{commit_sha}" if previous_tag else f"{base}/commits/{commit_sha}"
    return ReleaseRange(
        released_version=released_version,
        short_version=short_version(released_version),
        upper_ref=upper_ref,
        commit_sha=commit_sha,
        previous_tag=previous_tag,
        repo=repo,
        changelog_url=changelog_url,
    )


def list_commits(previous_tag: str | None, commit_sha: str) -> list[dict[str, str]]:
    range_ = f"{previous_tag}..{commit_sha}" if previous_tag else commit_sha
    output = try_run_cmd(["git", "log", range_, "--no-merges", "--pretty=format:%H%x09%s"])
    if not output:
        return []
    commits = []
    for line in output.splitlines():
        tab_idx = line.find("\t")
        if tab_idx == -1:
            continue
        sha = line[:tab_idx]
        subject = line[tab_idx + 1:]
        if sha and subject and not any(p.match(subject) for p in COMMIT_NOISE_PATTERNS):
            commits.append({"sha": sha, "subject": subject})
    return commits


# ---------------------------------------------------------------------------
# HTTP helpers
# ---------------------------------------------------------------------------

def _read_http_error_body(e: urllib.error.HTTPError, max_chars: int) -> str:
    try:
        return e.read().decode()[:max_chars]
    except Exception:
        return ""


# ---------------------------------------------------------------------------
# JIRA enrichment
# ---------------------------------------------------------------------------

def extract_jira_keys(commits: list[dict[str, str]]) -> list[str]:
    seen: set[str] = set()
    keys: list[str] = []
    for c in commits:
        for m in JIRA_KEY_REGEX.finditer(c["subject"]):
            k = m.group(0)
            if k not in seen:
                seen.add(k)
                keys.append(k)
    return keys


def fetch_jira_ticket(base_url: str, auth_header: str, key: str) -> dict | None:
    # Atlassian REST API v2 returns description as plain text (wiki markup),
    # which is much easier to feed into a prompt than the v3 ADF JSON.
    url = f"{base_url}/rest/api/2/issue/{key}?fields=summary,description,issuetype,parent"
    req = urllib.request.Request(url, headers={"Authorization": auth_header, "Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            data = json.loads(resp.read())
    except urllib.error.HTTPError as e:
        body = _read_http_error_body(e, JIRA_ERROR_BODY_PREVIEW_CHARS)
        detail = f" — {body}" if body else ""
        print(f"  {key}: {e.code} {e.reason}, skipped{detail}", file=sys.stderr)
        return None
    except Exception as e:
        print(f"  {key}: error fetching, skipped: {e}", file=sys.stderr)
        return None

    fields = (data.get("fields") or {})
    summary = (fields.get("summary") or "").strip()
    if not summary:
        return None
    description = str(fields.get("description") or "").strip()
    if len(description) > JIRA_DESCRIPTION_MAX_CHARS:
        description = description[:JIRA_DESCRIPTION_MAX_CHARS].rstrip() + "…"
    issue_type = ((fields.get("issuetype") or {}).get("name") or "").strip()
    parent = _parse_jira_parent(fields.get("parent"))

    return {"key": key, "summary": summary, "description": description, "issueType": issue_type, "parent": parent}


def _parse_jira_parent(parent_raw: dict | None) -> dict | None:
    if not parent_raw or not parent_raw.get("key"):
        return None
    parent_fields = parent_raw.get("fields") or {}
    status_raw = parent_fields.get("status") or {}
    return {
        "key": parent_raw["key"],
        "summary": (parent_fields.get("summary") or "").strip(),
        "issueType": ((parent_fields.get("issuetype") or {}).get("name") or "").strip(),
        "status": (status_raw.get("name") or "").strip(),
        # Jira's coarse status grouping: 'new' | 'indeterminate' | 'done' | 'undefined'.
        # More reliable across configurations than the human-readable status name.
        "statusCategory": ((status_raw.get("statusCategory") or {}).get("key") or "").strip(),
    }


def fetch_jira_tickets(commits: list[dict[str, str]]) -> list[dict]:
    base_url = environ.get("JIRA_BASE_URL", "").strip() or JIRA_DEFAULT_BASE_URL
    user = environ.get("JIRA_USER", "").strip()
    token = environ.get("JIRA_TOKEN", "").strip()
    if not user or not token:
        print("JIRA_USER / JIRA_TOKEN not set; skipping JIRA enrichment.", file=sys.stderr)
        return []
    keys = extract_jira_keys(commits)
    if not keys:
        print("No JIRA keys found in commit subjects.", file=sys.stderr)
        return []
    print(f"Fetching {len(keys)} JIRA ticket(s) from {base_url}…", file=sys.stderr)
    auth_header = "Basic " + base64.b64encode(f"{user}:{token}".encode()).decode()
    with ThreadPoolExecutor(max_workers=JIRA_MAX_WORKERS) as pool:
        return [ticket for ticket in pool.map(lambda key: fetch_jira_ticket(base_url, auth_header, key), keys) if ticket]


# ---------------------------------------------------------------------------
# Prompt construction and review summary
# ---------------------------------------------------------------------------

def render_parent_line(parent: dict | None) -> str:
    if not parent:
        return ""
    type_part = f" ({parent['issueType']})" if parent["issueType"] else ""
    summary = parent["summary"] or "(no summary)"
    status = parent["status"] or "unknown"
    category_part = f" [{parent['statusCategory']}]" if parent["statusCategory"] else ""
    return f"\n_Parent epic {parent['key']}{type_part}: {summary} — status: {status}{category_part}_"


def _prompt_section(tag: str, content: str) -> str:
    return f"<{tag}>\n{content}\n</{tag}>"


def _render_jira_tickets(jira_tickets: list[dict]) -> str:
    if not jira_tickets:
        return "(No JIRA tickets resolved for this release.)"
    jira_parts = []
    for ticket in jira_tickets:
        issue_type_part = f" ({ticket['issueType']})" if ticket["issueType"] else ""
        header = f"### {ticket['key']}{issue_type_part}: {ticket['summary']}"
        parent_line = render_parent_line(ticket.get("parent"))
        body = f"\n\n{ticket['description']}" if ticket["description"] else ""
        jira_parts.append(f"{header}{parent_line}{body}")
    return "\n\n".join(jira_parts)


def _resolve_output_path(raw_path: str) -> Path:
    base_dir = Path.cwd().resolve()
    target = (base_dir / raw_path).resolve()
    if not target.is_relative_to(base_dir):
        raise ValueError(f"Output path must stay within the working directory: {raw_path}")
    return target


def build_prompt(
    released_version: str,
    commits: list[dict[str, str]],
    jira_tickets: list[dict],
    evidence: ProductEvidence,
    owner_notes: str = "",
) -> str:
    short = short_version(released_version)

    if commits:
        commits_text = "\n".join(f"- {c['subject']} ({c['sha'][:SHORT_SHA_LENGTH]})" for c in commits)
    else:
        commits_text = "(No commits found between the previous tag and this one.)"

    sections = [
        f"Write GitHub release notes starting with `# SonarQube MCP Server v{short}`.",
        _prompt_section(
            "availability_diff",
            evidence.availability or "(No tagged documentation changes in this range.)",
        ),
        _prompt_section("commits", commits_text),
        _prompt_section(
            "pull_requests",
            evidence.pull_requests or "(No merged product PR descriptions resolved.)",
        ),
        _prompt_section("jira_tickets", _render_jira_tickets(jira_tickets)),
    ]
    if evidence.warnings:
        warnings_text = "Unresolved evidence for the release owner (omit these claims):\n" + "\n".join(evidence.warnings)
        sections.append(_prompt_section("unresolved_evidence", warnings_text))
    if owner_notes.strip():
        sections.append(_prompt_section("release_owner_context", owner_notes.strip()))
    return "\n\n".join(sections)


def format_review_summary(changelog_url: str, warnings: tuple[str, ...]) -> str:
    lines = [f"- [Full changelog]({changelog_url})"]
    lines.extend(f"- {warning}" for warning in warnings)
    return "\n".join(lines) + "\n"


# ---------------------------------------------------------------------------
# Anthropic API call
# ---------------------------------------------------------------------------

def call_anthropic(api_key: str, model: str, prompt: str) -> str:
    payload = json.dumps({
        "model": model,
        "max_tokens": MAX_TOKENS,
        "system": EDITORIAL_BRIEF,
        "messages": [{"role": "user", "content": prompt}],
    }).encode()
    req = urllib.request.Request(
        ANTHROPIC_API_URL,
        data=payload,
        headers={
            "content-type": "application/json",
            "x-api-key": api_key,
            "anthropic-version": ANTHROPIC_API_VERSION,
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            text = resp.read().decode()
    except urllib.error.HTTPError as e:
        body = _read_http_error_body(e, ERROR_BODY_PREVIEW_CHARS)
        raise RuntimeError(f"Anthropic API error {e.code} {e.reason}: {body}")

    try:
        parsed = json.loads(text)
    except json.JSONDecodeError:
        raise RuntimeError(f"Failed to parse Anthropic response as JSON: {text[:ERROR_BODY_PREVIEW_CHARS]}")

    if "error" in parsed:
        err = parsed["error"]
        raise RuntimeError(f"Anthropic API error: {err.get('type', 'unknown')}: {err.get('message', text)}")

    if parsed.get("stop_reason") == "max_tokens":
        raise RuntimeError("Anthropic response was truncated (stop_reason=max_tokens)")

    blocks = [
        b["text"].strip()
        for b in parsed.get("content", [])
        if b.get("type") == "text" and b.get("text")
    ]
    markdown = "\n\n".join(blocks).strip()
    if not markdown:
        raise RuntimeError("Anthropic response did not contain any text content")
    return markdown


# ---------------------------------------------------------------------------
# Entry point
# ---------------------------------------------------------------------------

def main() -> None:
    args = parse_args()
    released_version = args.tag or environ.get("RELEASED_VERSION", "")
    if not released_version:
        print("Missing released version: pass --tag or set RELEASED_VERSION.", file=sys.stderr)
        sys.exit(2)

    repo = environ.get("GITHUB_REPOSITORY", "").strip() or DEFAULT_GITHUB_REPO
    release_range = resolve_release_range(released_version, repo)
    if release_range.previous_tag:
        print(f"Using previous tag: {release_range.previous_tag}", file=sys.stderr)
    else:
        print("No previous release tag found — using full history up to the upper bound.", file=sys.stderr)

    commits = list_commits(release_range.previous_tag, release_range.commit_sha)
    print(f"Collected {len(commits)} commit(s).", file=sys.stderr)

    with ThreadPoolExecutor(max_workers=2) as pool:
        jira_future = pool.submit(fetch_jira_tickets, commits)
        product_future = pool.submit(
            collect, commits, release_range.previous_tag, release_range.commit_sha, release_range.repo
        )
        jira_tickets = jira_future.result()
        evidence = product_future.result()

    print(f"Enriched with {len(jira_tickets)} JIRA ticket(s).", file=sys.stderr)
    for warning in evidence.warnings:
        print(warning, file=sys.stderr)

    if review_file := environ.get("RELEASE_NOTES_REVIEW_FILE", "").strip():
        Path(review_file).write_text(
            format_review_summary(release_range.changelog_url, evidence.warnings),
            encoding="utf-8",
        )

    owner_notes = environ.get("RELEASE_OWNER_NOTES", "")
    prompt = build_prompt(released_version, commits, jira_tickets, evidence, owner_notes)

    if args.dry_run:
        if args.out:
            print("Note: --out is ignored in --dry-run mode (prompt is written to stdout).", file=sys.stderr)
        sys.stdout.write(EDITORIAL_BRIEF + "\n\n" + prompt + "\n")
        return

    api_key = environ.get("CLAUDE_CODE_API_KEY", "")
    if not api_key:
        print("CLAUDE_CODE_API_KEY is required (use --dry-run to skip the API call).", file=sys.stderr)
        sys.exit(2)

    model = environ.get("ANTHROPIC_MODEL", "").strip() or DEFAULT_MODEL
    print(f"Calling Anthropic ({model})…", file=sys.stderr)
    body = call_anthropic(api_key, model, prompt)
    markdown = f"{body}\n\n[Full changelog]({release_range.changelog_url})"

    sys.stdout.write(markdown + "\n")
    if args.out:
        output_path = _resolve_output_path(args.out)
        output_path.write_text(markdown + "\n", encoding="utf-8")
        print(f"Wrote {output_path}.", file=sys.stderr)


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        print(f"\nFailed: {e}", file=sys.stderr)
        sys.exit(1)
