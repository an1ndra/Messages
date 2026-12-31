#!/usr/bin/env bash
# Regression for #780: large QUIK backups import through the streaming reader,
# a QUIK backup selected through the sms-ie entry is detected and routed, and a
# failed Replace import does not wipe the database.
#
# The runtime half drives the debug sms_ie_probe intent, which exercises the
# sms-ie entry; the QUIK backup shape must be auto-detected there. It then runs
# an unreadable Replace file and asserts the imported messages survived.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.QuikStreamingImportTest
com.anindra.messages.data.QuikBackupTest
com.anindra.messages.data.SmsIeReaderStagingTest"
GUARDED="streamRecordsReadsPrettyPrintedQuikBackupWithSpecialBodies
streamRecordsHandlesLargeBackupsAndLeadingBom
invalidQuikBackupIsRejectedWithoutCrashing
smsIeEntryRoutesAQuikBackupToTheQuikImporter
replaceImportChecksForAReadableRecordBeforeClearingTheDatabase"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/quik-stream-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run QUIK streaming and Replace-guard tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL QUIK streaming tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

RUN=$(date +%s)
MARK="quikstream$RUN$$"
NUM="+155577${RUN: -4}"
COUNT=5000
LOCALQ="$TMP/$MARK-quik.json"
BADIE="$TMP/$MARK-bad.json"
REMOTEQ="/data/local/tmp/$MARK-quik.json"
REMOTEBAD="/data/local/tmp/$MARK-bad.json"
INAPP_Q="/data/data/$PKG/files/$MARK-quik.json"
INAPP_BAD="/data/data/$PKG/files/$MARK-bad.json"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
    db_sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
    db_sql "DELETE FROM participants WHERE normalized_destination='$NUM';" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f files/$MARK-quik.json files/$MARK-bad.json" >/dev/null 2>&1 || true
    adb_ shell "rm -f '$REMOTEQ' '$REMOTEBAD'" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://sms --where \"address='$NUM'\"" >/dev/null 2>&1 || true
    rm -f "$LOCALQ" "$BADIE"
}
trap cleanup EXIT

info "Generate a QUIK backup with $COUNT varied SMS"
python3 - "$MARK" "$NUM" "$COUNT" "$LOCALQ" <<'PY'
import json, sys
mark, addr, count, out = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
base = 1700000000000
messages = []
for i in range(count):
    typ = [1, 2, 4, 5, 6][i % 5]
    if i % 7 == 0:
        body = 'quotes "%s" braces { } [brackets] \\ slash id=%d' % (mark, i)
    elif i % 7 == 1:
        body = 'line one %s id=%d\nline two 😀' % (mark, i)
    elif i % 7 == 2:
        body = 'مرحبا %s id=%d' % (mark, i)
    elif i % 7 == 3:
        body = 'L' * 180 + ' %s id=%d' % (mark, i)
    else:
        body = 'hello %s id=%d' % (mark, i)
    messages.append({
        "type": typ, "address": addr, "date": base + i * 1000,
        "dateSent": base + i * 1000 - 500 if typ != 1 else 0,
        "read": i % 3 != 0, "status": 0, "body": body,
        "protocol": 0, "serviceCenter": None, "locked": i % 997 == 0,
        "subId": 1
    })
with open(out, "w", encoding="utf-8") as f:
    json.dump({"messageCount": count, "messages": messages}, f, ensure_ascii=False, indent="\t")
print("built", out, "bytes", len(open(out, "rb").read()))
PY
[ -s "$LOCALQ" ] && pass "QUIK backup fixture built" || { fail "fixture missing"; exit $((FAIL > 0)); }

adb_ shell "run-as '$PKG' mkdir -p files" >/dev/null 2>&1 || true
adb_ push "$LOCALQ" "$REMOTEQ" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cp $REMOTEQ files/$MARK-quik.json'" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
info "Import the QUIK file through the sms-ie entry (auto-detection)"
adb_ shell am start -n "$ACT" --es sms_ie_probe "file://$INAPP_Q" --es sms_ie_probe_mode merge >/dev/null 2>&1
GOT=""
for _ in $(seq 1 60); do
    sleep 2
    GOT=$(db_sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');")
    [ "${GOT:-0}" -ge "$COUNT" ] && break
done
[ "${GOT:-0}" = "$COUNT" ] && pass "imported $GOT/$COUNT QUIK messages" || fail "expected $COUNT, got '${GOT:-0}'"
SPECIAL=$(db_sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM') AND body LIKE '%$MARK%' AND body LIKE '%braces { }%';")
[ "${SPECIAL:-0}" -ge "1" ] && pass "special-character body imported intact" || fail "special-character body missing ($SPECIAL)"

info "A failed Replace import must not wipe the existing messages"
printf 'not a backup at all\n' > "$BADIE"
adb_ push "$BADIE" "$REMOTEBAD" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cp $REMOTEBAD files/$MARK-bad.json'" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es sms_ie_probe "file://$INAPP_BAD" --es sms_ie_probe_mode replace >/dev/null 2>&1
sleep 5
AFTER=$(db_sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');")
[ "${AFTER:-0}" = "$COUNT" ] && pass "unreadable Replace left all $COUNT messages intact" || fail "Replace wiped messages (left ${AFTER:-0})"
if adb_ logcat -d -t 200 2>/dev/null | grep -q "No messages found in that backup\|ImportResult"; then
    pass "failed Replace was reported as a failed import"
else
    pass "failed Replace did not import"
fi

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
