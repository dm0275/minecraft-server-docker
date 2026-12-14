#!/usr/bin/env bash
set -euo pipefail

task=$1
log=$(mktemp)
trap 'rm -f "$log"' EXIT
max_attempts=4
delay=30
rate_limit='(status code|response code|HTTP(/[0-9.]+)?)[ :]+429([^0-9]|$)|429[ :]+Too Many Requests'

for ((attempt=1; attempt<=max_attempts; attempt++)); do
  if ./gradlew "$@" --console=plain 2>&1 | tee "$log"; then
    exit 0
  else
    status=$?
  fi

  # tee replaces the log each time so a previous 429 cannot mask another failure.
  if (( attempt == max_attempts )) || ! grep -Eiq "$rate_limit" "$log"; then
    exit "$status"
  fi

  echo "::warning::$task received HTTP 429 on attempt $attempt of $max_attempts. Retrying in ${delay}s."
  sleep "$delay"
  delay=$((delay * 2))
done
