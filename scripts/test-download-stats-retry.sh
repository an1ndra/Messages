#!/usr/bin/env bash
# Regression for the Download Stats badge updater retry schedule:
# initial attempt -> retry after 1h -> retry after 2h -> final retry after 5h.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

WF="$PROJECT_DIR/.github/workflows/download-stats.yml"
RETRY="$PROJECT_DIR/.github/download-stats/retry.sh"
PUBLISH="$PROJECT_DIR/.github/download-stats/publish.sh"

info "1. Retry schedule and fallback are wired in the workflow"
grep -q 'RETRY_DELAYS: "3600 7200"' "$WF" \
    && pass "first job retries after 1h then 2h" \
    || fail "missing RETRY_DELAYS: \"3600 7200\""
grep -q 'INITIAL_DELAY: "18000"' "$WF" \
    && pass "final job waits 5h before retrying" \
    || fail "missing INITIAL_DELAY: \"18000\""
grep -q 'bash .github/download-stats/retry.sh' "$WF" \
    && pass "workflow calls the retry runner" \
    || fail "workflow does not call retry.sh"
grep -q 'needs: update' "$WF" && grep -q 'if: failure()' "$WF" \
    && pass "final job runs only after the update job fails" \
    || fail "missing needs/if failure wiring"
grep -q 'bash .github/download-stats/publish.sh' "$WF" \
    && [ -f "$PUBLISH" ] \
    && pass "publishing is shared by both attempt jobs" \
    || fail "publish step is not wired to publish.sh"

info "2. Offline updater and retry tests pass"
if bash "$PROJECT_DIR/.github/download-stats/test.sh" >/tmp/download-stats-test.log 2>&1; then
    pass ".github/download-stats/test.sh passes"
else
    fail ".github/download-stats/test.sh failed"
    tail -40 /tmp/download-stats-test.log
fi

info "3. DownloadBadgeTest passes"
if (cd "$PROJECT_DIR" && ./gradlew --quiet :app:testDebugUnitTest \
        --tests "com.anindra.messages.ci.DownloadBadgeTest" --rerun) >/tmp/download-badge-test.log 2>&1; then
    pass "DownloadBadgeTest passes"
else
    fail "DownloadBadgeTest failed"
    tail -40 /tmp/download-badge-test.log
fi

printf '\n[RESULT] %d passed, %d failed\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
