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
1. Resolves the previous release tag with `git describe`.
2. Collects commit subjects between the previous tag and the released one
   (or HEAD when the release tag has not been pushed yet).
3. Extracts JIRA keys from commit subjects and fetches their title/description
   and parent epic from the Atlassian REST API when JIRA_USER / JIRA_TOKEN are set.
4. Sends a prompt to the Anthropic Messages API and writes the Markdown result.

No third-party dependencies required — uses Python stdlib only.
"""

import argparse
import base64
import json
import re
import subprocess
import sys
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from os import environ
from pathlib import Path

from release_evidence import collect

ANTHROPIC_API_URL = "https://api.anthropic.com/v1/messages"
ANTHROPIC_API_VERSION = "2023-06-01"
DEFAULT_MODEL = "claude-sonnet-5-5"
EDITORIAL_BRIEF = Path(__file__).with_name("release-notes-brief.md").read_text(encoding="utf-8")
# Adaptive thinking and the final Markdown share this limit.
MAX_TOKENS = 8192
ERROR_BODY_PREVIEW_CHARS = 500
JIRA_ERROR_BODY_PREVIEW_CHARS = 200

# MAJOR.MINOR.PATCH — number of segments we keep for the user-facing short version.
SHORT_VERSION_SEGMENT_COUNT = 3

# MAJOR.MINOR.PATCH.BUILD — our release tag format.
RELEASE_TAG_GLOB = "[0-9]*.[0-9]*.[0-9]*.[0-9]*"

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
JIRA_BATCH_SIZE = 10
JIRA_DESCRIPTION_MAX_CHARS = 800

# ---------------------------------------------------------------------------
# CLI argument parsing
# ---------------------------------------------------------------------------

def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate GitHub release notes for the SonarQube MCP Server.",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="\n".join([
            "Environment variables:",
            "  RELEASED_VERSION    Release version (e.g. 1.19.0). Required without --tag.",
            "  CLAUDE_CODE_API_KEY Anthropic API key. Required unless --dry-run is set.",
            "  ANTHROPIC_MODEL     Override the model (default: " + DEFAULT_MODEL + ").",
            "  GH_TOKEN            Forwarded to `gh`; set by GitHub Actions.",
            "  JIRA_USER           JIRA account email for ticket context (optional).",
            "  JIRA_TOKEN          JIRA API token paired with JIRA_USER (optional).",
            "  JIRA_BASE_URL       Override the JIRA base URL (default: " + JIRA_DEFAULT_BASE_URL + ").",
        ]),
    )
    parser.add_argument("--out", metavar="FILE", help="Write generated Markdown to this file.")
    parser.add_argument("--baseline-out", metavar="FILE", help="Also generate the same prompt with Sonnet 4.6.")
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


def resolve_upper_bound(tag: str) -> str:
    """Return the tag if it already exists in git, otherwise HEAD (pre-release mode)."""
    resolved = try_run_cmd(["git", "rev-parse", "--verify", "--quiet", f"{tag}^{{commit}}"])
    if resolved:
        return tag
    print(
        f'Tag "{tag}" not found in local git; using HEAD as upper bound (pre-release mode).',
        file=sys.stderr,
    )
    return "HEAD"


def resolve_previous_tag(upper: str) -> str | None:
    prev = try_run_cmd([
        "git", "describe", "--tags", "--abbrev=0",
        f"--match={RELEASE_TAG_GLOB}", f"{upper}^",
    ])
    return prev or None


def list_commits(previous_tag: str | None, upper: str) -> list[dict[str, str]]:
    range_ = f"{previous_tag}..{upper}" if previous_tag else upper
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
    with ThreadPoolExecutor(max_workers=JIRA_BATCH_SIZE) as pool:
        return [ticket for ticket in pool.map(lambda key: fetch_jira_ticket(base_url, auth_header, key), keys) if ticket]


# ---------------------------------------------------------------------------
# Prompt construction
# ---------------------------------------------------------------------------

def render_parent_line(parent: dict | None) -> str:
    if not parent:
        return ""
    type_part = f" ({parent['issueType']})" if parent["issueType"] else ""
    summary = parent["summary"] or "(no summary)"
    status = parent["status"] or "unknown"
    category_part = f" [{parent['statusCategory']}]" if parent["statusCategory"] else ""
    return f"\n_Parent epic {parent['key']}{type_part}: {summary} — status: {status}{category_part}_"


def build_prompt(released_version: str, commits: list[dict[str, str]], jira_tickets: list[dict], evidence: dict) -> str:
    short = short_version(released_version)

    if commits:
        commits_text = "\n".join(f"- {c['subject']} ({c['sha']})" for c in commits)
    else:
        commits_text = "(No commits found between the previous tag and this one.)"

    if jira_tickets:
        jira_parts = []
        for t in jira_tickets:
            issue_type_part = f" ({t['issueType']})" if t["issueType"] else ""
            header = f"### {t['key']}{issue_type_part}: {t['summary']}"
            parent_line = render_parent_line(t.get("parent"))
            body = f"\n\n{t['description']}" if t["description"] else ""
            jira_parts.append(f"{header}{parent_line}{body}")
        jira_text = "\n\n".join(jira_parts)
    else:
        jira_text = "(No JIRA tickets resolved for this release.)"

    return "\n".join([
        f"Write GitHub release notes starting with # SonarQube MCP Server v{short}.",
        "Release evidence", "Tagged changes to tool documentation:", evidence["availability"],
        "In-range commit subjects:", commits_text, "Merged product PRs:", evidence["pullRequests"],
        "Jira background:", jira_text, "Release owner context:", environ.get("RELEASE_OWNER_NOTES", ""),
    ])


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

    upper = resolve_upper_bound(released_version)

    previous_tag = resolve_previous_tag(upper)
    if previous_tag:
        print(f"Using previous tag: {previous_tag}", file=sys.stderr)
    else:
        print("No previous release tag found — using full history up to the upper bound.", file=sys.stderr)

    commits = list_commits(previous_tag, upper)
    print(f"Collected {len(commits)} commit(s).", file=sys.stderr)

    jira_tickets = fetch_jira_tickets(commits)
    print(f"Enriched with {len(jira_tickets)} JIRA ticket(s).", file=sys.stderr)

    evidence = collect(commits, upper, previous_tag)
    prompt = build_prompt(released_version, commits, jira_tickets, evidence)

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
    def generate(selected_model):
        print(f"Calling Anthropic ({selected_model})…", file=sys.stderr)
        body = call_anthropic(api_key, selected_model, prompt)
        return f"{body}\n\n[Full changelog]({evidence['changelog']})"

    if args.baseline_out:
        Path(args.baseline_out).write_text(generate("claude-sonnet-4-6") + "\n", encoding="utf-8")
    markdown = generate(model)

    sys.stdout.write(markdown + "\n")
    if args.out:
        with open(args.out, "w", encoding="utf-8") as f:
            f.write(markdown + "\n")
        print(f"Wrote {args.out}.", file=sys.stderr)


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        print(f"\nFailed: {e}", file=sys.stderr)
        sys.exit(1)
