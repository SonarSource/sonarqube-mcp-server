#!/usr/bin/env bash
set -euo pipefail

PLACEHOLDER_MARKER="Release notes pending. Generation failed"
PLACEHOLDER_BODY="${PLACEHOLDER_MARKER} — please write them manually before running full-release.yml."
USABLE_BODY_JQ='(. // "") | test("\\S") and (contains($placeholder) | not)'

list_releases() {
  gh api --paginate --slurp "repos/$GH_REPO/releases?per_page=100"
}

find_draft() {
  # A draft can exist before its tag, so find it by its release record.
  jq -ce --arg version "$VERSION" '
    [.[][] | select(.tag_name == $version)] |
    if length <= 1 and all(.[]; .draft) then . else error("Already published or ambiguous drafts for " + $version) end'
}

# A new build may be promoted while the operator is still editing a draft on this branch.
previous_draft() {
  jq -c --arg version "$VERSION" --arg branch "$BRANCH" --arg placeholder "$PLACEHOLDER_BODY" '
    ($version | split(".")) as $parts | ($parts[:3] | join(".")) as $short |
    [.[][] | select(.draft and .target_commitish == $branch) |
      select((.body // "" | gsub("^\\s+|\\s+$"; "")) as $text | $text != "" and $text != $placeholder) |
      .tag_name as $tag |
      if $tag == $short then . + {build: -1}
      elif ($tag | startswith($short + ".")) then . + {build: ($tag | ltrimstr($short + ".") | select(test("^[0-9]+$")) | tonumber)}
      else empty end |
      select(.build < ($parts[3] | tonumber))] | max_by(.build) // empty'
}

carried_body() {
  # Only retarget the generator's changelog link. Keep the previous draft available at its original URL.
  jq -jr --arg version "$VERSION" --arg repo "https://github.com/$GH_REPO/" '
    .tag_name as $old | ($old | split(".") | join("\\.")) as $tag |
    .body | split("\n") | map(
      if startswith("[Full changelog](" + $repo + "compare/") or startswith("[Full changelog](" + $repo + "commits/")
      then sub("(?<boundary>\\.\\.\\.|/)" + $tag + "\\)(?<cr>\\r?)$"; .boundary + $version + ")" + .cr)
      else . end) | join("\n")'
}

has_usable_draft_body() {
  local matches_json="$1"
  jq -e --arg placeholder "$PLACEHOLDER_MARKER" "length == 1 and (.[0].body | ${USABLE_BODY_JQ})" <<< "$matches_json" >/dev/null
}

can_refresh_draft() {
  local matches_json="$1"
  jq -e --arg placeholder "$PLACEHOLDER_BODY" \
    '(.[0].body // "") | gsub("^\\s+|\\s+$"; "") | . == "" or . == $placeholder' <<< "$matches_json" >/dev/null
}

is_usable_file() {
  local file_path="$1"
  [[ -f "$file_path" ]] && jq -Rs -e --arg placeholder "$PLACEHOLDER_MARKER" "$USABLE_BODY_JQ" < "$file_path" >/dev/null
}

case "${1:-}" in
  placeholder)
    printf '%s\n' "$PLACEHOLDER_BODY"
    ;;
  prepare)
    releases=$(list_releases)
    matches=$(find_draft <<< "$releases")
    url=$(jq -r '.[0].html_url // empty' <<< "$matches")
    draft_id=$(jq -r '.[0].id // empty' <<< "$matches")
    if [[ -z "$draft_id" ]]; then
      previous=$(previous_draft <<< "$releases")
      notes_file=release-notes.md
      status="created"
      if [[ -n "$previous" ]]; then
        notes_file=$(mktemp)
        trap 'rm -f "$notes_file"' EXIT
        carried_body <<< "$previous" > "$notes_file"
        jq -r '"carried-from=" + .html_url' <<< "$previous" >> "$GITHUB_OUTPUT"
        status="carried-forward"
      fi
      url=$(gh release create "$VERSION" --target "$BRANCH" --title "$VERSION" --notes-file "$notes_file" --draft)
    elif ! can_refresh_draft "$matches"; then
      echo "Keeping the existing draft. The new candidate is in the release-notes artifact."
      status="kept"
    elif is_usable_file release-notes.md; then
      jq -Rs '{body: .}' release-notes.md | gh api -X PATCH "repos/$GH_REPO/releases/$draft_id" --input - >/dev/null
      echo "Updated the existing placeholder draft with freshly generated release notes."
      status="updated"
    else
      echo "Keeping the existing placeholder draft because generation did not produce usable notes."
      status="kept"
    fi
    echo "draft-url=$url" >> "$GITHUB_OUTPUT"
    echo "draft-status=$status" >> "$GITHUB_OUTPUT"
    ;;
  review)
    if [[ "$REVIEWED" != true ]]; then
      echo "::error::Review the draft and confirm it when starting Full release."
      exit 1
    fi
    releases=$(list_releases)
    matches=$(find_draft <<< "$releases")
    if ! has_usable_draft_body "$matches"; then
      if [[ "$matches" == "[]" ]]; then
        previous=$(previous_draft <<< "$releases")
        if [[ -n "$previous" ]]; then
          jq -r '"::error::The edited draft is for " + .tag_name + " (" + .html_url + "). Run Prepare release notes for the new build and review its changes."' <<< "$previous"
          exit 1
        fi
      fi
      echo "::error::Prepare the draft and replace empty or placeholder notes before publishing."
      exit 1
    fi
    jq -jr '.[0].body' <<< "$matches" > reviewed-release-notes.md
    jq -r '"draft-id=" + (.[0].id | tostring)' <<< "$matches" >> "$GITHUB_OUTPUT"
    ;;
  publish)
    if [[ "$VERSION" != "$RELEASED_VERSION" ]]; then
      echo "::error::Reviewed notes are for $VERSION, but the release published $RELEASED_VERSION. Review the notes for the published version before applying them."
      exit 1
    fi
    if [[ ! "${DRAFT_ID:-}" =~ ^[0-9]+$ ]]; then
      echo "::error::Invalid or missing DRAFT_ID: '${DRAFT_ID:-}'."
      exit 1
    fi
    gh release edit "$RELEASED_VERSION" --notes-file reviewed-release-notes.md
    # Fetch the draft directly by ID; preserve any post-review human edits or in-place promotion.
    if draft=$(gh api "repos/$GH_REPO/releases/$DRAFT_ID"); then
      if jq -e --rawfile reviewed reviewed-release-notes.md '.draft == true and .body == $reviewed' <<< "$draft" >/dev/null; then
        gh api -X DELETE "repos/$GH_REPO/releases/$DRAFT_ID"
      elif jq -e '.draft == true' <<< "$draft" >/dev/null; then
        echo "::warning::Draft release $DRAFT_ID was modified after review; keeping it to preserve later edits."
      fi
    elif ! jq -e '(.status | tostring) == "404"' <<< "$draft" >/dev/null 2>&1; then
      echo "::warning::Published notes were updated, but draft $DRAFT_ID could not be checked for cleanup. See the GitHub API error above."
    fi
    ;;
  *) exit 2 ;;
esac
