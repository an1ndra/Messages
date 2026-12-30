#!/usr/bin/env bash
# Regression for #780: two identical incoming SMS arriving within two minutes
# are two messages, not one, and provider updates that land while a sync is
# already running must not be lost.
#
# The JUnit half pins the queued-resync path; the runtime half injects two
# identical inbound SMS into the phone's store, does a fresh import, and checks
# both survive.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.ProviderSyncCompletenessTest
com.anindra.messages.data.GroupSendProviderIdTest"
GUARDED="aSyncRequestedDuringARunningPassIsQueuedNotDropped
requeryDuringASyncAlsoQueuesTheNextPass
aDatabaseSwapResumesAnyPendingSync
blankProviderSmsPlaceholdersAreNotImportedAsEmptyBubbles
onlyOutgoingGroupRowsMayJoinAnExistingMessage"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/provider-sync-complete-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run provider-sync completeness tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL provider-sync tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

RUN=$(date +%s)
MARK="syncsame$RUN$$"
NUM="+1555977${RUN: -4}"
BODY="Identical inbound $MARK"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'
}
provider_count() {
    adb_ shell "content query --uri content://sms --projection body --where \"body='$BODY'\"" 2>/dev/null \
        | grep -c "body=$BODY" | tr -d '\r'
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://sms --where \"address='$NUM' OR body='$BODY'\"" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Fresh app state; another SMS app owns the role while the SMS are injected"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
adb_ shell pm clear "$PKG" >/dev/null 2>&1 || true
PROVDB=""
for cand in /data/user/0/com.android.providers.telephony/databases/mmssms.db \
            /data/user_de/0/com.android.providers.telephony/databases/mmssms.db; do
    if adb_su "test -f '$cand'" >/dev/null 2>&1; then PROVDB="$cand"; break; fi
done
if [ -n "$PROVDB" ]; then
    adb_su "sqlite3 '$PROVDB' \"DELETE FROM part; DELETE FROM addr; DELETE FROM pdu; DELETE FROM threads; DELETE FROM sms; DELETE FROM canonical_addresses; DELETE FROM attachments;\"" >/dev/null 2>&1 || true
else
    fail "telephony provider DB not found (root required)"
    exit $((FAIL > 0))
fi
# QUIK's restore can leave blank-body MMS placeholders as SMS rows; seed one
# so the sync must ignore it instead of rendering an empty bubble.
NOW_MS=$(( $(date +%s) * 1000 ))
adb_su "sqlite3 '$PROVDB' \"INSERT INTO sms(_id,thread_id,address,date,date_sent,protocol,read,status,type,reply_path_present,subject,body,service_center,locked,error_code,seen,sub_id) VALUES(1,1,'$NUM',$NOW_MS,$NOW_MS,0,1,0,1,0,'','','',0,0,1,1);\"" >/dev/null 2>&1 || true
# Hand the role away first: otherwise our own SMS receiver writes the two rows
# directly and the provider sync under test never has to import them.
adb_ shell cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging >/dev/null 2>&1 || true

info "Inject two identical inbound SMS within seconds"
adb_ emu sms send "$NUM" "$BODY" >/dev/null 2>&1 || { fail "could not inject first SMS"; exit $((FAIL > 0)); }
sleep 1
adb_ emu sms send "$NUM" "$BODY" >/dev/null 2>&1 || { fail "could not inject second SMS"; exit $((FAIL > 0)); }
sleep 1
PROV=$(provider_count)
[ "${PROV:-0}" -ge 2 ] && pass "provider holds both identical SMS ($PROV)" \
    || { fail "provider holds only ${PROV:-0} copy; cannot test the import"; exit $((FAIL > 0)); }

info "Give the app the role, grant SMS access and cold launch"
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
bash "$(dirname "$0")/grant-permissions.sh" >/dev/null 2>&1 || true
for p in READ_SMS SEND_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" android.permission.$p >/dev/null 2>&1 || true
done
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
GOT=""
for _ in $(seq 1 30); do
    sleep 1
    GOT=$(db_sql "SELECT COUNT(*) FROM messages WHERE body='$BODY';")
    [ "${GOT:-0}" -ge 2 ] && break
done
[ "${GOT:-0}" = "2" ] && pass "both identical incoming SMS were imported" \
    || fail "imported ${GOT:-0} of 2 identical incoming SMS (second was collapsed into the first)"
BLANKS=$(db_sql "SELECT COUNT(*) FROM messages WHERE trim(body)='';")
[ "${BLANKS:-0}" = "0" ] && pass "blank provider placeholder was skipped (no empty bubble)" \
    || fail "imported ${BLANKS:-0} blank provider message(s) as empty bubbles"

ID1=$(db_sql "SELECT sys_id FROM messages WHERE body='$BODY' ORDER BY id ASC LIMIT 1;")
ID2=$(db_sql "SELECT sys_id FROM messages WHERE body='$BODY' ORDER BY id DESC LIMIT 1;")
[ -n "$ID1" ] && [ -n "$ID2" ] && [ "$ID1" != "$ID2" ] \
    && pass "each message owns its own provider row ($ID1, $ID2)" \
    || fail "provider ids are not distinct ('$ID1', '$ID2')"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
