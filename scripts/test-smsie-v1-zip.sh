#!/usr/bin/env bash
# Regression for #780: an older sms-ie v1 backup packaged as a ZIP holds a
# pretty-printed JSON array in messages.json. Reading it line by line treated
# every line as a record and reported "record could not be read" for the whole
# file, so incoming (and outgoing) SMS never imported.
#
# The JUnit guards cover content-based format detection and streaming array
# parsing; the runtime probe imports a genuine v1-in-ZIP fixture and asserts
# both the inbox and sent SMS arrive in the app.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.SmsIeReaderStagingTest
com.anindra.messages.data.SmsIeBackupTest
com.anindra.messages.data.QuikBackupTest"
GUARDED="aZipHoldingAV1PrettyPrintedJsonArrayYieldsEveryRecord
stagesAV2ArchiveAndKeepsPartsOnDisk
stagesAV1JsonArray"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/smsie-v1-zip-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run sms-ie reader tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL sms-ie reader tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

if ! adb_ root >/dev/null 2>&1; then
    info "Runtime v1-in-ZIP import skipped (adb root unavailable)"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi

MARK="v1zip$(date +%s)$$"
ADDR="+15558820${MARK: -3}"
TMPZIP="$TMP/smsie-v1-$MARK.zip"
REMOTE="/data/local/tmp/smsie-v1-$MARK.zip"
INAPP="/data/data/$PKG/files/smsie-v1-$MARK.zip"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' sh -c 'rm -f files/$(basename "$INAPP")'" >/dev/null 2>&1 || true
    adb_ shell "rm -f $REMOTE" >/dev/null 2>&1 || true
    db_sql "DELETE FROM messages WHERE body LIKE '%$MARK%'; DELETE FROM conversations WHERE address='$ADDR';" >/dev/null 2>&1 || true
    rm -f "$TMPZIP"
}
trap cleanup EXIT

info "Build a v1 pretty-printed JSON array inside a ZIP"
python3 - "$MARK" "$ADDR" "$TMPZIP" <<'PY'
import json, sys, zipfile
mark, addr, out = sys.argv[1:4]
records = [
    {"_id": "1", "thread_id": "1", "address": addr, "date": "1790279506000",
     "read": "0", "type": "1", "body": "v1zip inbox %s" % mark, "sub_id": "1"},
    {"_id": "2", "thread_id": "1", "address": addr, "date": "1790279507000",
     "read": "1", "type": "2", "body": "v1zip sent %s" % mark, "sub_id": "1"},
]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("messages.json", json.dumps(records, indent=2))
PY
[ -s "$TMPZIP" ] && pass "v1-in-ZIP fixture built" || { fail "could not build fixture"; exit $((FAIL > 0)); }

adb_ push "$TMPZIP" "$REMOTE" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cp $REMOTE files/$(basename "$INAPP")'" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es sms_ie_probe "file://$INAPP" >/dev/null 2>&1

info "Both inbox and sent SMS import from the array"
GOT=""
for _ in $(seq 1 25); do
    sleep 1
    GOT=$(db_sql "SELECT COUNT(*) FROM messages WHERE body LIKE '%$MARK%';")
    [ "${GOT:-0}" -ge 2 ] && break
done
[ "${GOT:-0}" -ge 2 ] && pass "imported $GOT messages from the v1 ZIP" || fail "expected 2 messages, saw '${GOT:-nothing}'"
IN=$(db_sql "SELECT COUNT(*) FROM messages WHERE body='v1zip inbox $MARK' AND is_me=0 AND status='received';")
OUT=$(db_sql "SELECT COUNT(*) FROM messages WHERE body='v1zip sent $MARK' AND is_me=1 AND status='sent';")
[ "$IN" = "1" ] && pass "incoming SMS stored as received" || fail "incoming SMS missing ($IN)"
[ "$OUT" = "1" ] && pass "sent SMS stored as sent" || fail "sent SMS missing ($OUT)"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
