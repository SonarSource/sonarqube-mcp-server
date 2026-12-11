"""Collect product evidence from the release range for the notes editor."""

from dataclasses import dataclass
import json
import re
import subprocess
import sys

AVAILABILITY_DOCS = ("README.md", "docs/architecture.md")
AVAILABILITY_MAX_CHARS = 24_000
PR_BATCH_SIZE = 20
PR_BODY_MAX_CHARS = 1_600
PR_QUERY_TIMEOUT_SECONDS = 60

CAG_UPDATE = re.compile(
    r"\b(?:bump(?:ed)?|updat(?:e|ed)|upgrad(?:e|ed))\s+(?:the\s+)?(?:bundled\s+)?"
    r"(?:CAG|(?:sonar[- ])?context[- ]augmentation)\b|"
    r"\b(?:CAG|(?:sonar[- ])?context[- ]augmentation)\s+(?:version\s+)?(?:to\s+|→\s*)?v?\d+\.\d+",
    re.IGNORECASE,
)
RELEASE_NOTES_HEADING = re.compile(r"^(#{1,6})[ \t]+release notes[ \t:#]*$", re.IGNORECASE | re.MULTILINE)
UNFINISHED_MARKER = re.compile(r"\b(?:TODO|TBD)\b", re.IGNORECASE)
HTML_COMMENT = re.compile(r"<!--.*?-->", re.DOTALL)
PR_NOISE_HEADING = re.compile(
    r"^#{1,6}\s+(?:validation|verification|testing|test plan|summary by gitar)\b",
    re.IGNORECASE | re.MULTILINE,
)
MARKDOWN_REF_LINK = re.compile(r"^\[[^\]]+\]:.*$", re.MULTILINE)
TRAILING_PR_NUMBER = re.compile(r"\(#(\d+)\)\s*$")
RENOVATE_HEADER = re.compile(r"^This PR contains the following updates:\s*$", re.MULTILINE)
COMMIT_SHA_REGEX = re.compile(r"^[0-9a-f]{40}$")

PR_GRAPHQL_FIELDS = "number title body mergedAt repository{nameWithOwner}"


@dataclass(frozen=True)
class ProductEvidence:
    pull_requests: str
    availability: str
    warnings: tuple[str, ...]


def release_section(body: str) -> str:
    body = HTML_COMMENT.sub("", body)
    heading = RELEASE_NOTES_HEADING.search(body)
    if not heading:
        return ""
    boundary = rf"^(?:#{{1,{len(heading[1])}}}[ \t]+|[ \t]*(?:-{{3,}}|_{{3,}}|\*{{3,}})[ \t]*$)"
    section = re.split(boundary, body[heading.end():], maxsplit=1, flags=re.MULTILINE)[0].strip()
    if UNFINISHED_MARKER.search(section):
        return ""
    return section


def pr_context(body: str) -> str:
    if RENOVATE_HEADER.search(body):
        return ""
    # Bot summaries and test logs frequently repeat changes in less precise language.
    prose = PR_NOISE_HEADING.split(body, maxsplit=1)[0]
    prose = HTML_COMMENT.sub("", prose)
    return MARKDOWN_REF_LINK.sub("", prose).strip()[:PR_BODY_MAX_CHARS]


def _build_pr_query(batch: list[dict[str, str]]) -> str:
    selections: list[str] = []
    for i, commit in enumerate(batch):
        number = TRAILING_PR_NUMBER.search(commit["subject"])
        if number:
            lookup = f"pullRequest(number:{number[1]}){{{PR_GRAPHQL_FIELDS}}}"
        else:
            sha_literal = json.dumps(commit["sha"])
            lookup = (
                f"object(expression:{sha_literal})"
                f"{{... on Commit{{associatedPullRequests(first:10){{nodes{{{PR_GRAPHQL_FIELDS}}}}}}}}}"
            )
        selections.append(f"c{i}:{lookup}")
    return "query($owner:String!,$name:String!){repository(owner:$owner,name:$name){" + " ".join(selections) + "}}"


def lookup_prs(batch: list[dict[str, str]], repo: str) -> dict | None:
    owner, sep, name = repo.partition("/")
    if not sep or not owner or not name:
        print(f"Invalid repository identifier for PR lookup: {repo!r}", file=sys.stderr)
        return None
    query = _build_pr_query(batch)
    try:
        result = subprocess.run(
            ["gh", "api", "graphql", "-f", "query=" + query, "-f", "owner=" + owner, "-f", "name=" + name],
            capture_output=True,
            text=True,
            timeout=PR_QUERY_TIMEOUT_SECONDS,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        print(f"GitHub PR lookup failed: {exc}", file=sys.stderr)
        return None

    try:
        payload = json.loads(result.stdout)
    except json.JSONDecodeError:
        payload = None

    data = payload.get("data") if isinstance(payload, dict) else None
    repository = data.get("repository") if isinstance(data, dict) else None
    detail = result.stderr.strip() or (f"exit status {result.returncode}" if result.returncode else "")
    if isinstance(repository, dict):
        # A failed alias can make gh exit nonzero even when the other aliases succeeded.
        if result.returncode:
            print(f"GitHub PR lookup returned partial data: {detail}", file=sys.stderr)
        return repository
    print(f"GitHub PR lookup failed: {detail or 'no repository data'}", file=sys.stderr)
    return None


def _merged_prs_for_item(item: dict | None, repo: str) -> list[dict]:
    if not isinstance(item, dict):
        return []
    if "number" in item:
        candidates = [item]
    else:
        connection = item.get("associatedPullRequests")
        candidates = connection.get("nodes") if isinstance(connection, dict) else None
        if not isinstance(candidates, list):
            return []
    target_repo = repo.lower()
    return [
        pr
        for pr in candidates
        if isinstance(pr, dict)
        and isinstance(pr.get("number"), int)
        and isinstance(pr.get("body") or "", str)
        and pr.get("mergedAt")
        and isinstance(pr.get("repository"), dict)
        and str(pr["repository"].get("nameWithOwner") or "").lower() == target_repo
    ]


def _extract_pr_note(pr: dict, commit_subject: str, repo: str) -> tuple[str | None, str | None]:
    number = pr["number"]
    pr_title = pr.get("title") or ""
    body = (pr.get("body") or "").replace("\r\n", "\n")
    if CAG_UPDATE.search(f"{pr_title} {commit_subject}"):
        excerpt = release_section(body)
        if not excerpt:
            return None, f"Fill in the product-specific Release Notes for https://github.com/{repo}/pull/{number}."
    else:
        excerpt = pr_context(body)
    if not excerpt:
        return None, None
    return f"#{number} {pr_title}\n{excerpt}", None


def _collect_commit_evidence(
    commit: dict[str, str],
    item: dict | None,
    repo: str,
    seen: set[int],
) -> tuple[list[str], list[str]]:
    prs = _merged_prs_for_item(item, repo)
    if not prs:
        if CAG_UPDATE.search(commit["subject"]):
            return [], [f"Check the Context Augmentation update in https://github.com/{repo}/commit/{commit['sha']}."]
        return [], []
    notes: list[str] = []
    warnings: list[str] = []
    for pr in prs:
        number = pr["number"]
        if number in seen:
            continue
        seen.add(number)
        note, warning = _extract_pr_note(pr, commit["subject"], repo)
        if note:
            notes.append(note)
        if warning:
            warnings.append(warning)
    return notes, warnings


def notes_for_commits(commits: list[dict[str, str]], repo: str) -> tuple[str, list[str]]:
    notes: list[str] = []
    warnings: list[str] = []
    seen: set[int] = set()
    for start in range(0, len(commits), PR_BATCH_SIZE):
        batch = commits[start:start + PR_BATCH_SIZE]
        data = lookup_prs(batch, repo)
        if data is None:
            warnings.append(f"PR descriptions unavailable for the batch starting at commit {batch[0]['sha']}.")
            data = {}
        for i, commit in enumerate(batch):
            commit_notes, commit_warnings = _collect_commit_evidence(commit, data.get(f"c{i}"), repo, seen)
            notes.extend(commit_notes)
            warnings.extend(commit_warnings)
    return "\n\n".join(notes), warnings


def availability_diff(previous_tag: str | None, commit_sha: str) -> str:
    if not previous_tag:
        return ""
    if not COMMIT_SHA_REGEX.fullmatch(commit_sha) or previous_tag.startswith("-"):
        raise ValueError(f"Invalid git revision range: {previous_tag!r}..{commit_sha!r}")
    result = subprocess.run(
        ["git", "diff", "--no-color", "--unified=2", previous_tag, commit_sha, "--", *AVAILABILITY_DOCS],
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        detail = result.stderr.strip() or f"exit status {result.returncode}"
        print(f"Could not collect documentation diff ({previous_tag}..{commit_sha}): {detail}", file=sys.stderr)
        return ""
    return result.stdout.strip()[:AVAILABILITY_MAX_CHARS]


def collect(
    commits: list[dict[str, str]],
    previous_tag: str | None,
    commit_sha: str,
    repo: str,
) -> ProductEvidence:
    pr_notes, warnings = notes_for_commits(commits, repo)
    diff = availability_diff(previous_tag, commit_sha)
    return ProductEvidence(pull_requests=pr_notes, availability=diff, warnings=tuple(warnings))
