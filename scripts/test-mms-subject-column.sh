#!/usr/bin/env bash
# Regression for the MMS provider subject column: `content://mms` exposes the
# subject as `sub`, not `subject`. A subject-only MMS (no text part) must import
# its subject as the message body.
source "$(dirname "$0")/env.sh"
set -euo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="mms_sub_$(date +%s)_$$"
ADDRESS="+1555$(date +%s | tail -c 8)"
STAMP=$(date +%s)
provider() { adb_ shell "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }
local_query() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM pdu WHERE tr_id='$MARKER'; DELETE FROM threads WHERE recipient_ids IN (SELECT CAST(_id AS TEXT) FROM canonical_addresses WHERE address='$ADDRESS'); DELETE FROM canonical_addresses WHERE address='$ADDRESS';" >/dev/null || true
    local_query "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS'); DELETE FROM conversations WHERE address='$ADDRESS'; DELETE FROM participants WHERE normalized_destination='$ADDRESS';" >/dev/null || true
}
trap cleanup EXIT
provider "BEGIN; INSERT INTO canonical_addresses(address) VALUES('$ADDRESS'); INSERT INTO threads(recipient_ids,date) VALUES(CAST(last_insert_rowid() AS TEXT),${STAMP}000); INSERT INTO pdu(thread_id,date,msg_box,m_type,read,sub,sub_id,tr_id) VALUES(last_insert_rowid(),$STAMP,1,132,1,'$MARKER',-1,'$MARKER'); INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$ADDRESS',137,106 FROM pdu WHERE tr_id='$MARKER'; COMMIT;" >/dev/null
FIXTURE=$(provider "SELECT COUNT(*) FROM pdu JOIN addr ON addr.msg_id=pdu._id JOIN threads ON threads._id=pdu.thread_id WHERE pdu.tr_id='$MARKER' AND pdu.sub='$MARKER' AND pdu.msg_box=1 AND pdu.m_type=132 AND addr.address='$ADDRESS' AND addr.type=137;")
[[ "$FIXTURE" == 1 ]] || { fail 'subject-only MMS fixture exists in provider'; exit 1; }
pass 'subject-only MMS fixture exists in provider'
[[ "$(provider "SELECT COUNT(*) FROM part JOIN pdu ON pdu._id=part.mid WHERE pdu.tr_id='$MARKER';")" == 0 ]] || { fail 'fixture has no parts'; exit 1; }
pass 'fixture carries no text part'
adb_ shell am force-stop "$PKG" >/dev/null
adb_ shell am start -n "$ACT" >/dev/null
sleep 5
for _ in 1 2 3 4 5 6 7 8; do
    [[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$MARKER';")" == 1 ]] && break
    sleep 2
done
if [[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$MARKER';")" == 1 ]]; then
    pass 'subject-only MMS imported with subject as body'
else
    fail 'subject-only MMS imported with subject as body'
    adb_ logcat -d -s RepoSync:I | tail -20 || true
fi
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$MARKER';")" == 1 ]] && pass 'one imported row' || fail 'one imported row'
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
