#!/usr/bin/env bash
set -euo pipefail

# Keep checkout credentials disabled. Both setup jobs fetch full history.
plan=$(mktemp -d)
trap 'rm -rf "$plan"' EXIT
python3 .github/scripts/publish_plan.py "$plan"
matrix=$(jq -ce 'select(.include | type == "array")' output.json)
count=$(jq '.include | length' <<< "$matrix")
cat "$plan/summary.md" >> "$GITHUB_STEP_SUMMARY"
printf 'matrix=%s\ncount=%s\n' "$matrix" "$count" >> "$GITHUB_OUTPUT"
