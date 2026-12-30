#!/usr/bin/env bash
# Regression for #780: another SMS app restoring the provider can reuse an
# existing SMS _id for a different message. Sync used to trust the old
# message_provider_ids mapping and skip the new incoming message forever.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.ProviderLinkageTest
com.anindra.messages.data.ProviderSyncCompletenessTest"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/provider-id-reuse-gradle.log"
args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"
info "Run provider linkage unit tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL provider-linkage tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"

RUN=$(date +%s)
MARK="idreuse$RUN$$"
NUM="+1555955${RUN: -4}"
BODY_OLD="$MARK old sent"
BODY_NEW="$MARK missing incoming"
PROVDB=""
for cand in /data/user/0/com.android.providers.telephony/databases/mmssms.db \
            /data/user_de/0/com.android.providers.telephony/databases/mmssms.db; do
    if adb_su "test -f '$cand'" >/dev/null 2>&1; then PROVDB="$cand"; break; fi
done
[ -n "$PROVDB" ] || { fail "telephony provider DB not found (root required)"; exit $((FAIL > 0)); }

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_su "sqlite3 '$PROVDB' 'DELETE FROM sms; DELETE FROM threads; DELETE FROM canonical_addresses;'" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Seed provider SMS _id=1 as an old sent message and sync it"
cleanup
adb_ shell pm clear "$PKG" >/dev/null 2>&1 || true
NOW=$(( $(date +%s) * 1000 ))
adb_ shell cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging >/dev/null 2>&1 || true
adb_su "sqlite3 '$PROVDB' \"INSERT INTO sms(_id,thread_id,address,date,date_sent,protocol,read,status,type,reply_path_present,subject,body,service_center,locked,error_code,seen,sub_id) VALUES(1,1,'$NUM',$NOW,$NOW,0,1,0,2,0,'','$BODY_OLD','',0,0,1,1);\"" >/dev/null 2>&1
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
bash "$(dirname "$0")/grant-permissions.sh" >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
OLD=0
for _ in $(seq 1 20); do
    sleep 1
    OLD=$(db_sql "SELECT COUNT(*) FROM messages WHERE body='$BODY_OLD';")
    [ "${OLD:-0}" = "1" ] && break
done
[ "${OLD:-0}" = "1" ] && pass "old message imported and mapped to provider id 1" || { fail "old message not imported"; exit $((FAIL > 0)); }

info "Reuse provider _id=1 for a new incoming message"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_su "sqlite3 '$PROVDB' \"DELETE FROM sms; INSERT INTO sms(_id,thread_id,address,date,date_sent,protocol,read,status,type,reply_path_present,subject,body,service_center,locked,error_code,seen,sub_id) VALUES(1,1,'$NUM',$((NOW+3600000)),$((NOW+3600000)),0,1,0,1,0,'','$BODY_NEW','',0,0,1,1);\"" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
NEW=0
for _ in $(seq 1 20); do
    sleep 1
    NEW=$(db_sql "SELECT COUNT(*) FROM messages WHERE body='$BODY_NEW' AND is_me=0;")
    [ "${NEW:-0}" = "1" ] && break
done
[ "${NEW:-0}" = "1" ] && pass "new incoming row with reused provider id was imported" \
    || fail "reused provider id hid the incoming message (found '${NEW:-0}')"
NEW_SYS=$(db_sql "SELECT sys_id FROM messages WHERE body='$BODY_NEW' AND is_me=0 LIMIT 1;")
[ "${NEW_SYS:-}" = "1" ] && pass "incoming message owns provider id 1" \
    || fail "incoming message sys_id is '${NEW_SYS:-}' instead of 1"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
