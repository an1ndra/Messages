#!/usr/bin/env bash
# Runs a command, optionally waiting before the first attempt and between retries.
#
#   INITIAL_DELAY   seconds to sleep before the first attempt (default 0)
#   RETRY_DELAYS    space-separated seconds to wait before each retry
#
# The workflow uses:
#   initial attempt, wait 1h, retry, wait 2h, retry
#   then a separate final job: wait 5h, final retry
set -uo pipefail

initial="${INITIAL_DELAY:-0}"
if [ "$initial" -gt 0 ] 2>/dev/null; then
    echo "Waiting ${initial}s before the first attempt..."
    sleep "$initial"
fi

delays=()
if [ -n "${RETRY_DELAYS:-}" ]; then
    # shellcheck disable=SC2206
    delays=(${RETRY_DELAYS})
fi

attempt=1
while true; do
    if "$@"; then
        exit 0
    else
        status=$?
    fi

    retry_index=$((attempt - 1))
    if [ "$retry_index" -ge "${#delays[@]}" ]; then
        echo "Attempt ${attempt} failed and no retries remain (exit ${status})." >&2
        exit "$status"
    fi

    delay="${delays[$retry_index]}"
    echo "Attempt ${attempt} failed (exit ${status}); waiting ${delay}s before retry $((attempt + 1))..." >&2
    sleep "$delay"
    attempt=$((attempt + 1))
done
