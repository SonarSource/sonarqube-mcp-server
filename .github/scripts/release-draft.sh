#!/usr/bin/env bash
set -euo pipefail

list_releases() {
  gh api --paginate --slurp "repos/$GH_REPO/releases?per_page=100"
}

find_draft() {
  # A draft can exist before its tag, so find it by its release record.
  list_releases | jq -ce --arg version "$VERSION" '
    [.[][] | select(.tag_name == $version)] |
    if length <= 1 and all(.[]; .draft) then . else error("Already published or ambiguous drafts for " + $version) end'
}

case "$1" in
  prepare)
    matches=$(find_draft)
    url=$(jq -r '.[0].html_url // empty' <<< "$matches")
    if [[ -z "$url" ]]; then
      url=$(gh release create "$VERSION" --target "$BRANCH" --title "$VERSION" --notes-file release-notes.md --draft)
    else
      echo "Keeping the existing draft. The new candidate is in the release-notes artifact."
    fi
    echo "draft-url=$url" >> "$GITHUB_OUTPUT"
    ;;
  review)
    if [[ "$REVIEWED" != true ]]; then
      echo "::error::Review the draft and confirm it when starting Full release."
      exit 1
    fi
    matches=$(find_draft)
    if ! jq -e 'length == 1 and (.[0].body // "" | test("\\S") and (contains("Release notes pending. Generation failed") | not))' <<< "$matches" >/dev/null; then
      echo "::error::Prepare the draft and replace empty or placeholder notes before publishing."
      exit 1
    fi
    jq -jr '.[0].body' <<< "$matches" > reviewed-release-notes.md
    jq -r '"draft-id=" + (.[0].id | tostring)' <<< "$matches" >> "$GITHUB_OUTPUT"
    ;;
  publish)
    gh release edit "$RELEASED_VERSION" --notes-file reviewed-release-notes.md
    # A release can promote the draft in place. Preserve any subsequent human edits.
    draft=$(list_releases | jq -c --argjson id "$DRAFT_ID" '[.[][] | select(.id == $id and .draft)] | first')
    if jq -e --rawfile reviewed reviewed-release-notes.md '. != null and .body == $reviewed' <<< "$draft" >/dev/null; then
      gh api -X DELETE "repos/$GH_REPO/releases/$DRAFT_ID"
    fi
    ;;
  *) exit 2 ;;
esac
