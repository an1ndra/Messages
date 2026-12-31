#!/usr/bin/env bash
# Regression for contact-photo startup behaviour:
#   - the avatar pass starts during Application.onCreate (launch splash);
#   - a warm list/resume does not re-query Contacts for addresses this process
#     already resolved;
#   - a timestamp-only bump does not reload every avatar.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.ContactPhotoPrefetchTest
com.anindra.messages.data.ContactPhotoStoreTest
com.anindra.messages.data.ContactPhotoBatchTest
com.anindra.messages.ui.ContactAvatarLoadingTest
com.anindra.messages.data.ContactRefreshWiringTest"
GUARDED="theApplicationStartsTheAvatarPassDuringSplash
thePrefetchRunsOnlyOncePerProcessAndOnlyWithContactsPermission
aWarmListDoesNotRequeryAddressesThisProcessAlreadyResolved
aTimestampOnlyChangeDoesNotReloadThePhoto"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/contact-photo-prefetch-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run contact-photo prefetch and store tests"
rm -rf "$RESULTS"
(cd "$PROJECT_DIR" && ./gradlew :app:testDebugUnitTest --rerun-tasks "${args[@]}") >"$LOG" 2>&1 || true
if [ ! -d "$RESULTS" ]; then
    fail "the tests produced no results (build or compile failed)"
    grep -E '^e: |error:|FAILURE:|FAILED' "$LOG" | head -20 | sed 's/^/       /'
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi

read -r TOTAL FAILURES ERRORS CASES MISSING <<<"$(
  python3 - "$RESULTS" "$(printf '%s\n' "$CLASSES" | tr '\n' ' ')" \
      "$(printf '%s\n' "$GUARDED" | tr '\n' ' ')" <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
results, classes, wanted = sys.argv[1], set(sys.argv[2].split()), sys.argv[3].split()
total = failures = errors = 0
cases = set()
for path in glob.glob(os.path.join(results, 'TEST-*.xml')):
    suite = ET.parse(path).getroot()
    if suite.tag != 'testsuite' or suite.get('name', '') not in classes:
        continue
    total += int(suite.get('tests', 0))
    failures += int(suite.get('failures', 0))
    errors += int(suite.get('errors', 0))
    cases.update(c.get('name') for c in suite.iter('testcase'))
missing = [n for n in wanted if n not in cases]
print(total, failures, errors, len(cases), ' '.join(missing))
PY
)"

info "Results"
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL contact-photo tests ran" || fail "no contact-photo tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

echo ""
info "Summary: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
