#!/usr/bin/env bash
# Regression for #780: SMS Backup & Restore writes incoming MMS with a CC
# (address type 130) beside the sender (137) and destination (151). The
# importer used to reject any address type outside 137/151, silently skipping
# every incoming MMS from that backup.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.MmsCcAddressTest
com.anindra.messages.data.MmsPeerTest
com.anindra.messages.data.MmsSupportTest"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/mms-cc-address-gradle.log"
args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"
info "Run MMS peer unit tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL MMS peer tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"

PROVDB=""
for cand in /data/user/0/com.android.providers.telephony/databases/mmssms.db \
            /data/user_de/0/com.android.providers.telephony/databases/mmssms.db; do
    if adb_su "test -f '$cand'" >/dev/null 2>&1; then PROVDB="$cand"; break; fi
done
[ -n "$PROVDB" ] || { fail "telephony provider DB not found (root required)"; exit $((FAIL > 0)); }

RUN=$(date +%s)
MARK="mmscc$RUN$$"
ADDRESS="+1555944${RUN: -4}"
OWN="+33677833582"
STAMP=$(date +%s)
provider() { adb_su "sqlite3 '$PROVDB' \"$1\"" 2>/dev/null | tr -d '\r'; }
local_query() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM pdu WHERE tr_id='$MARK'; DELETE FROM threads WHERE recipient_ids IN (SELECT CAST(_id AS TEXT) FROM canonical_addresses WHERE address='$ADDRESS'); DELETE FROM canonical_addresses WHERE address='$ADDRESS';" >/dev/null 2>&1 || true
    local_query "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS'); DELETE FROM conversations WHERE address='$ADDRESS'; DELETE FROM participants WHERE normalized_destination='$ADDRESS';" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Seed an incoming provider MMS with a CC address type (130)"
cleanup
provider "BEGIN; INSERT INTO canonical_addresses(address) VALUES('$ADDRESS'); INSERT INTO threads(recipient_ids,date) VALUES(CAST(last_insert_rowid() AS TEXT),${STAMP}000); INSERT INTO pdu(thread_id,date,msg_box,m_type,read,sub_id,tr_id) VALUES(last_insert_rowid(),$STAMP,1,132,1,-1,'$MARK'); INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$ADDRESS',130,106 FROM pdu WHERE tr_id='$MARK'; INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$ADDRESS',137,106 FROM pdu WHERE tr_id='$MARK'; INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$OWN',151,106 FROM pdu WHERE tr_id='$MARK'; INSERT INTO part(mid,ct,text,chset) SELECT _id,'text/plain','$MARK incoming mms text',106 FROM pdu WHERE tr_id='$MARK'; COMMIT;" >/dev/null
FIXTURE=$(provider "SELECT COUNT(*) FROM pdu JOIN addr ON addr.msg_id=pdu._id JOIN part ON part.mid=pdu._id WHERE pdu.tr_id='$MARK' AND addr.type=130 AND part.text='$MARK incoming mms text';")
[ "${FIXTURE:-0}" -ge 1 ] && pass "incoming MMS fixture with type-130 address exists" \
    || { fail "could not seed provider MMS fixture"; exit $((FAIL > 0)); }

info "Sync the provider MMS into the app"
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
bash "$(dirname "$0")/grant-permissions.sh" >/dev/null 2>&1 || true
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
GOT=""
for _ in $(seq 1 20); do
    sleep 1
    GOT=$(local_query "SELECT COUNT(*) FROM messages WHERE body='$MARK incoming mms text' AND is_me=0;")
    [ "${GOT:-0}" -ge 1 ] && break
done
[ "${GOT:-0}" = "1" ] && pass "incoming MMS with CC address was imported" \
    || fail "incoming MMS was skipped (found '${GOT:-0}')"

if adb_ logcat -d -t 300 2>/dev/null | grep -q "MMS skipped: group or unverified phone participants"; then
    fail "log still reports the incoming MMS as unverified"
else
    pass "incoming MMS was not rejected as an unverified address"
fi

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
