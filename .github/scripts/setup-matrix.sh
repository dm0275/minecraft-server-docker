#!/usr/bin/env bash
set -euo pipefail

bash .github/scripts/gradle-with-retry.sh "$1"
matrix=$(jq -ce 'select(.include | type == "array" and length > 0)' output.json)
printf 'matrix=%s\n' "$matrix" >> "$GITHUB_OUTPUT"
