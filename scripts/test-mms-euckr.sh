#!/usr/bin/env bash
source "$(dirname "$0")/env.sh"
set -euo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="euckr666_$(date +%s)_$$"
ADDRESS="+1555$(date +%s | tail -c 8)00"
ADDRESS2="+1555$(date +%s | tail -c 8)01"
STAMP=$(date +%s)
CLEAN="안녕하세요 $MARKER"
WESTERN="Café $MARKER"
provider() { adb_ shell "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }
local_query() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
# The provider text column as a Korean carrier's LMS leaves it when its
# EUC-KR bytes were read one byte per char: Latin-1 mojibake (#666).
MANGLED=$(python3 -c "import sys; sys.stdout.write(sys.argv[1].encode('euc-kr').decode('iso-8859-1'))" "$CLEAN")
case "$MANGLED" in *"'"*|*'"'*|*'$'*|*'\'*|*'`'*) fail 'mangled fixture is shell-safe'; exit 1;; esac
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM pdu WHERE tr_id IN ('$MARKER','${MARKER}w'); DELETE FROM threads WHERE recipient_ids IN (SELECT CAST(_id AS TEXT) FROM canonical_addresses WHERE address IN ('$ADDRESS','$ADDRESS2')); DELETE FROM canonical_addresses WHERE address IN ('$ADDRESS','$ADDRESS2');" >/dev/null || true
    local_query "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDRESS','$ADDRESS2')); DELETE FROM conversations WHERE address IN ('$ADDRESS','$ADDRESS2'); DELETE FROM participants WHERE normalized_destination IN ('$ADDRESS','$ADDRESS2');" >/dev/null || true
}
trap cleanup EXIT
provider "BEGIN; INSERT INTO canonical_addresses(address) VALUES('$ADDRESS'); INSERT INTO threads(recipient_ids,date) VALUES(CAST(last_insert_rowid() AS TEXT),${STAMP}000); INSERT INTO pdu(thread_id,date,msg_box,m_type,read,sub_id,tr_id) VALUES(last_insert_rowid(),$STAMP,1,132,1,-1,'$MARKER'); INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$ADDRESS',137,106 FROM pdu WHERE tr_id='$MARKER'; INSERT INTO part(mid,ct,text,chset) SELECT _id,'text/plain','$MANGLED',38 FROM pdu WHERE tr_id='$MARKER'; COMMIT;" >/dev/null
FIXTURE=$(provider "SELECT COUNT(*) FROM part JOIN pdu ON pdu._id=part.mid WHERE pdu.tr_id='$MARKER' AND part.text='$MANGLED' AND part.chset=38;")
[[ "$FIXTURE" == 1 ]] || { fail 'EUC-KR mangled fixture exists in provider'; exit 1; }
pass 'EUC-KR mangled fixture exists in provider'
provider "BEGIN; INSERT INTO canonical_addresses(address) VALUES('$ADDRESS2'); INSERT INTO threads(recipient_ids,date) VALUES(CAST(last_insert_rowid() AS TEXT),${STAMP}001); INSERT INTO pdu(thread_id,date,msg_box,m_type,read,sub_id,tr_id) VALUES(last_insert_rowid(),$STAMP,1,132,1,-1,'${MARKER}w'); INSERT INTO addr(msg_id,address,type,charset) SELECT _id,'$ADDRESS2',137,106 FROM pdu WHERE tr_id='${MARKER}w'; INSERT INTO part(mid,ct,text,chset) SELECT _id,'text/plain','$WESTERN',4 FROM pdu WHERE tr_id='${MARKER}w'; COMMIT;" >/dev/null
restart() {
    adb_ shell am force-stop "$PKG" >/dev/null
    adb_ shell am start -n "$ACT" >/dev/null
    sleep 5
    if dump_ui && grep -Fq 'Set as default SMS app?' "$TMP/ui.xml"; then
        tap_text 'Not now'
        sleep 2
    fi
}
restart
for _ in 1 2 3 4 5 6; do
    [[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$CLEAN';")" == 1 ]] && break
    sleep 2
done
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$CLEAN';")" == 1 ]] && pass 'mangled EUC-KR body imported as Korean' || fail 'mangled EUC-KR body imported as Korean'
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$MANGLED';")" == 0 ]] && pass 'no Latin-1 mangled body stored' || fail 'no Latin-1 mangled body stored'
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$WESTERN';")" == 1 ]] && pass 'Western Latin-1 body left alone' || fail 'Western Latin-1 body left alone'
restart
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$CLEAN';")" == 1 ]] && pass 'reimport is idempotent' || fail 'reimport duplicated or lost the Korean body'
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDRESS" >/dev/null
sleep 3
FOUND=0
for _ in 1 2 3; do
    if dump_ui && grep -Fq '안녕하세요' "$TMP/ui.xml"; then FOUND=1; break; fi
    sleep 2
done
[[ "$FOUND" == 1 ]] && pass 'Korean text rendered in conversation' || fail 'Korean text missing in conversation'
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
