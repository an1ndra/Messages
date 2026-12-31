#!/usr/bin/env bash
# Regression for #696 follow-up: a mojibake body repaired on screen must also
# be rewritten in the system provider, otherwise a backup tool or another SMS
# app reading content://sms or content://mms still sees `Ã§` and garbled emojis.
#
# Fails on the pre-fix build: the app repaired only its local database, leaving
# the provider rows untouched.
source "$(dirname "$0")/env.sh"
set -euo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="provider696_$(date +%s)_$$"
STAMP=$(date +%s)
ADDRESS="+1555$(date +%s | tail -c 8)10"
SMS_ADDRESS="+1555$(date +%s | tail -c 8)11"
CLEAN="François a reçu ça 😀 à Noël"
CLEAN_SMS="Déjà vu ça 😀"
SMS_DATE=$((STAMP * 1000 + 7))
provider() { adb_ shell "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }
local_query() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
MANGLED=$(python3 -c "import sys; sys.stdout.write(sys.argv[1].encode('utf-8').decode('iso-8859-1'))" "$CLEAN")
MANGLED_SMS=$(python3 -c "import sys; sys.stdout.write(sys.argv[1].encode('utf-8').decode('iso-8859-1'))" "$CLEAN_SMS")
for value in "$MANGLED" "$MANGLED_SMS"; do
    case "$value" in *"'"*|*'"'*|*'$'*|*'\'*|*'`'*) fail 'mangled fixture is shell-safe'; exit 1;; esac
done
[[ "$MANGLED" == *"Ã§"* ]] || { fail 'mangled MMS fixture carries Latin-1 mojibake'; exit 1; }
[[ "$MANGLED_SMS" == *"Ã§"* ]] || { fail 'mangled SMS fixture carries Latin-1 mojibake'; exit 1; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM pdu WHERE tr_id='$MARKER'; DELETE FROM sms WHERE address='$SMS_ADDRESS'; DELETE FROM threads WHERE recipient_ids IN (SELECT CAST(_id AS TEXT) FROM canonical_addresses WHERE address='$ADDRESS'); DELETE FROM canonical_addresses WHERE address='$ADDRESS';" >/dev/null || true
    local_query "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDRESS','$SMS_ADDRESS')); DELETE FROM conversations WHERE address IN ('$ADDRESS','$SMS_ADDRESS'); DELETE FROM participants WHERE normalized_destination IN ('$ADDRESS','$SMS_ADDRESS');" >/dev/null || true
}
trap cleanup EXIT
provider "BEGIN; INSERT INTO sms(address,body,date,type,read) VALUES('$SMS_ADDRESS','$MANGLED_SMS',$SMS_DATE,1,1); INSERT INTO canonical_addresses(address) VALUES('$ADDRESS'); INSERT INTO threads(recipient_ids,date) VALUES(CAST(last_insert_rowid() AS TEXT),${STAMP}000); INSERT INTO pdu(thread_id,date,msg_box,m_type,read,sub_id,tr_id) VALUES(last_insert_rowid(),$STAMP,1,132,1,-1,'$MARKER'); INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$ADDRESS',137,106 FROM pdu WHERE tr_id='$MARKER'; INSERT INTO part(mid,ct,text,chset) SELECT _id,'text/plain','$MANGLED',106 FROM pdu WHERE tr_id='$MARKER'; INSERT INTO part(mid,ct,seq,chset) SELECT _id,'image/png',3,106 FROM pdu WHERE tr_id='$MARKER'; COMMIT;" >/dev/null
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$SMS_ADDRESS' AND body='$MANGLED_SMS';")" == 1 ]] && pass 'mangled SMS fixture exists in provider' || fail 'mangled SMS fixture exists in provider'
[[ "$(provider "SELECT COUNT(*) FROM part JOIN pdu ON pdu._id=part.mid WHERE pdu.tr_id='$MARKER' AND part.text='$MANGLED';")" == 1 ]] && pass 'mangled MMS fixture exists in provider' || fail 'mangled MMS fixture exists in provider'
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null
adb_ shell am start -n "$ACT" >/dev/null
sleep 5
if dump_ui && grep -Fq 'Set as default SMS app?' "$TMP/ui.xml"; then
    tap_text 'Not now'
    sleep 2
fi
for _ in 1 2 3 4 5 6 7 8; do
    SMS_OK=$(provider "SELECT COUNT(*) FROM sms WHERE address='$SMS_ADDRESS' AND body='$CLEAN_SMS';")
    MMS_OK=$(provider "SELECT COUNT(*) FROM part JOIN pdu ON pdu._id=part.mid WHERE pdu.tr_id='$MARKER' AND part.text='$CLEAN' AND part.chset=106;")
    [[ "$SMS_OK" == 1 && "$MMS_OK" == 1 ]] && break
    sleep 2
done
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$SMS_ADDRESS' AND body='$CLEAN_SMS';")" == 1 ]] && pass 'provider SMS body rewritten clean' || fail 'provider SMS body rewritten clean'
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$SMS_ADDRESS' AND body='$MANGLED_SMS';")" == 0 ]] && pass 'no mangled provider SMS body left' || fail 'no mangled provider SMS body left'
[[ "$(provider "SELECT COUNT(*) FROM part JOIN pdu ON pdu._id=part.mid WHERE pdu.tr_id='$MARKER' AND part.text='$CLEAN' AND part.chset=106;")" == 1 ]] && pass 'provider MMS caption rewritten clean' || fail 'provider MMS caption rewritten clean'
[[ "$(provider "SELECT COUNT(*) FROM part JOIN pdu ON pdu._id=part.mid WHERE pdu.tr_id='$MARKER' AND part.text='$MANGLED';")" == 0 ]] && pass 'no mangled provider MMS caption left' || fail 'no mangled provider MMS caption left'
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$CLEAN';")" == 1 ]] && pass 'local MMS body still clean' || fail 'local MMS body still clean'
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$CLEAN_SMS';")" == 1 ]] && pass 'local SMS body still clean' || fail 'local SMS body still clean'
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
