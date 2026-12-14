#!/usr/bin/env bash
set -euo pipefail

# Keep checkout credentials disabled. Both setup jobs fetch full history.
plan=$(mktemp -d)
trap 'rm -rf "$plan"' EXIT
mkdir -p "$plan/config"
: > "$plan/paths"
selection=changed
base=
case "$GITHUB_EVENT_NAME" in
  pull_request)
    # HEAD is GitHub's test merge, so compare it directly with the PR base.
    base=$PR_BASE_SHA
    ;;
  push)
    # Only successful automatic runs cover all pending changes. A targeted
    # workflow_dispatch may have published just one image.
    base=$(gh api "repos/$GITHUB_REPOSITORY/actions/workflows/publish.yaml/runs?branch=master&status=success&per_page=100" \
      --jq '[.workflow_runs[] | select(.event == "push" or .event == "schedule")][0].head_sha // empty')
    ;;
  schedule) selection=all ;;
  workflow_dispatch)
    selection=${IMAGES:-all}
    if [[ "$selection" == changed ]]; then
      echo "::error::Choose all or specify image IDs." >&2
      exit 1
    fi
    ;;
  *) echo "Unexpected event: $GITHUB_EVENT_NAME" >&2; exit 1 ;;
esac

if [[ "$selection" == changed ]]; then
  if [[ "$base" =~ ^[a-f0-9]{40}$ ]] && git merge-base --is-ancestor "$base" HEAD 2>/dev/null; then
    git diff --name-only --no-renames -z "$base" HEAD > "$plan/paths"
    echo "Comparing image inputs with $base"
    for family in vanilla forge fabric; do
      path="config/$family-versions.yaml"
      if ! git show "$base:$path" > "$plan/$path"; then
        echo "::warning::Missing baseline configuration. Selecting all images."
        selection=all
        break
      fi
    done
  else
    echo "::warning::No usable baseline. Selecting all images."
    selection=all
  fi
fi
printf '%s' "$selection" > "$plan/selection"

unset GH_TOKEN
export IMAGE_PLAN_DIR="$plan"
bash .github/scripts/gradle-with-retry.sh "$1"
matrix=$(jq -ce 'select(.include | type == "array")' output.json)
count=$(jq '.include | length' <<< "$matrix")
cat "$plan/summary.md" >> "$GITHUB_STEP_SUMMARY"
printf 'matrix=%s\ncount=%s\n' "$matrix" "$count" >> "$GITHUB_OUTPUT"
