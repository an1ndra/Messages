#!/usr/bin/env bash
# Regression for #780: QUIK backups include MMS rows with an empty text body;
# those must not import as blank bubbles, while normal text messages still do.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.QuikEmptyBodyTest
com.anindra.messages.data.QuikStreamingImportTest"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/quik-empty-body-gradle.log"
args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run empty-body unit tests"
rm -rf "$RESULTS"
(cd "$PROJECT_DIR" && ./gradlew :app:testDebugUnitTest --rerun-tasks "${args[@]}") >"$LOG" 2>&1 || true
if [ ! -d "$RESULTS" ]; then
    fail "the tests produced no results (build or compile failed)"
    grep -E '^e: |error:|FAILURE:|FAILED' "$LOG" | head -20 | sed 's/^/       /'
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi
read -r TOTAL FAILURES ERRORS <<<"$(
  python3 - "$RESULTS" "$(printf '%s\n' "$CLASSES" | tr '\n' ' ')" <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
results, classes = sys.argv[1], set(sys.argv[2].split())
total = failures = errors = 0
for path in glob.glob(os.path.join(results, 'TEST-*.xml')):
    suite = ET.parse(path).getroot()
    if suite.tag != 'testsuite' or suite.get('name', '') not in classes:
        continue
    total += int(suite.get('tests', 0))
    failures += int(suite.get('failures', 0))
    errors += int(suite.get('errors', 0))
print(total, failures, errors)
PY
)"
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL empty-body tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"

RUN=$(date +%s)
MARK="quikbody$RUN$$"
NUM="+1555966${RUN: -4}"
LOCALQ="$TMP/$MARK-quik.json"
REMOTEQ="/data/local/tmp/$MARK-quik.json"
INAPP="/data/data/$PKG/files/$MARK-quik.json"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
    db_sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' sh -c 'rm -f files/$MARK-quik.json'" >/dev/null 2>&1 || true
    adb_ shell "rm -f '$REMOTEQ'" >/dev/null 2>&1 || true
    rm -f "$LOCALQ"
}
trap cleanup EXIT

info "Build a QUIK backup with text, empty-body and whitespace-only rows"
python3 - "$NUM" "$MARK" "$LOCALQ" <<'PY'
import json, sys
num, mark, out = sys.argv[1], sys.argv[2], sys.argv[3]
msgs = [
    {"type": 1, "address": num, "date": 1700000001000, "body": mark + " hello"},
    {"type": 1, "address": num, "date": 1700000002000, "body": ""},
    {"type": 2, "address": num, "date": 1700000003000, "body": "  \n"},
    {"type": 2, "address": num, "date": 1700000004000, "body": mark + " reply"},
]
json.dump({"messageCount": len(msgs), "messages": msgs}, open(out, "w"), indent="\t")
PY
adb_ shell "run-as '$PKG' mkdir -p files" >/dev/null 2>&1 || true
adb_ push "$LOCALQ" "$REMOTEQ" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cp $REMOTEQ files/$MARK-quik.json'" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es sms_ie_probe "file://$INAPP" --es sms_ie_probe_mode merge >/dev/null 2>&1
TOTAL_LOCAL=""
for _ in $(seq 1 30); do
    sleep 1
    TOTAL_LOCAL=$(db_sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');")
    [ "${TOTAL_LOCAL:-0}" -ge 2 ] && break
done
[ "${TOTAL_LOCAL:-0}" = "2" ] && pass "only the two text messages were imported" \
    || fail "expected 2 imported messages, got '${TOTAL_LOCAL:-0}'"
BLANK=$(db_sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM') AND trim(body)='';")
[ "${BLANK:-0}" = "0" ] && pass "no blank bubbles were created" || fail "$BLANK blank bubble(s) imported"
TEXT=$(db_sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM') AND body LIKE '%$MARK%';")
[ "${TEXT:-0}" = "2" ] && pass "both text bodies kept their content" || fail "expected 2 text bodies, got '${TEXT:-0}'"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
