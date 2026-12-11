#!/usr/bin/env bash
set -u -o pipefail

log_file=$(mktemp) || exit 1
trap 'rm -f "$log_file"' EXIT

"$@" 2>&1 | tee "$log_file"
status=$?
if (( status == 0 )); then
    exit 0
fi
if ! grep -Eq 'https?://(repo\.maven\.apache\.org|repo1\.maven\.org)/.*(status code 429|429 Too Many Requests)' "$log_file"; then
    exit "$status"
fi

delay=$((30 + RANDOM % 30))
echo "Maven Central returned HTTP 429. Retrying in ${delay}s."
sleep "$delay" || exit "$status"
"$@"
