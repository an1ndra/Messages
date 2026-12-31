#!/usr/bin/env bash
# Regression for #685: a home-list search result shows the message that
# matched the query under the contact name, not the conversation's latest
# snippet (which is what the row used before).
#
# JUnit guards cover the preview replacement and the held match map; the
# runtime pass seeds a thread whose keyword sits in an older message while a
# newer unrelated message owns the conversation snippet, then searches it.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.ui.ConversationPreviewTest
com.anindra.messages.ui.HeldMessageMatchesTest
com.anindra.messages.ui.ConversationSearchTest"
GUARDED="searchMatchShowsTheMatchingMessageInsteadOfTheLatestSnippetOrDraft
matchingMessagePreviewsAreHeldWithTheirIds
homeSearchRowsPreviewTheMatchedMessageInsteadOfTheLatestSnippet"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/home-search-snippet-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run search-preview JUnit guards"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL search-preview tests ran" || fail "no search-preview tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

if ! adb_ shell true >/dev/null 2>&1; then
    info "Runtime search check skipped (no device)"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi

if ! adb_ root >/dev/null 2>&1 && ! adb_ shell run-as "$PKG" pwd >/dev/null 2>&1; then
    info "Runtime search check skipped (no root or run-as access)"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi

KW="needle$(date +%s)$$"
NAME="SearchSnippet"
NUM="+15559990685"
TS=$(( $(date +%s) * 1000 ))

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed an older matching message under a newer unrelated snippet"
cleanup
sql "INSERT INTO conversations(address,name,snippet,timestamp,last_is_me) VALUES('$NUM','$NAME','latest unrelated tail',$TS,0);"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'the $KW lives here',$TS,0,'received','text' FROM conversations WHERE address='$NUM';"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'latest unrelated tail',$TS+60000,0,'received','text' FROM conversations WHERE address='$NUM';"

info "Search the home list for the older keyword"
adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
adb_ shell wm dismiss-keyguard >/dev/null 2>&1
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 5
if ! tap_contains "Search" >/dev/null 2>&1; then fail "no Search button"; exit 1; fi
sleep 1
type_text "$KW" >/dev/null 2>&1
GOT=""
for i in 1 2 3 4 5; do
    sleep 2
    dump_ui >/dev/null 2>&1 || continue
    if grep -q "the $KW lives here" "$TMP/ui.decoded.xml" 2>/dev/null; then GOT="match"; break; fi
done
if [ "$GOT" = "match" ]; then
    pass "the row previews the message that matched the search"
else
    fail "row still previews the latest message instead of the match"
fi
if dump_ui >/dev/null 2>&1 && grep -q "latest unrelated tail" "$TMP/ui.decoded.xml" 2>/dev/null; then
    fail "the unrelated latest snippet is still shown in search results"
else
    pass "the unrelated latest snippet is not used as the result preview"
fi

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
