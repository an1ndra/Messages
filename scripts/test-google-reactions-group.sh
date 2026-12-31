#!/usr/bin/env bash
# Issue #711 follow-up: Google Messages reaction notices in group chats arrive
# as text-only MMS rows in the group thread, so the MMS provider importer must
# apply them to the quoted message instead of storing another bubble. Also
# repairs notices already stored as bubbles and stays idempotent across syncs.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

sql() { echo "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db"; }

[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
provider() { adb_ shell "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }

HAIR=$'\u200a'; ZW=$'\u200b'; ZWNJ=$'\u200c'; LQ=$'\u201c'; RQ=$'\u201d'
STAMP=$(date +%s)
MARKER="reaction711group_${STAMP}_$$"
SUFFIX=$(printf '%04d' $((STAMP % 10000)))
SENDER="+1555${SUFFIX}1"
OTHER="+1555${SUFFIX}2"
TARGET="He needs food $STAMP"
NOTICE="${HAIR}${ZW}👍${ZW} to ${LQ}${HAIR}${TARGET}${HAIR}${RQ}${HAIR}"
REMOVE="${HAIR}Removed ${ZWNJ}👍${ZWNJ} from ${LQ}${HAIR}${TARGET}${HAIR}${RQ}${HAIR}"
TS=$(( STAMP * 1000 ))
TID=""

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM part WHERE mid IN (SELECT _id FROM pdu WHERE tr_id LIKE '$MARKER%'); DELETE FROM addr WHERE mid IN (SELECT _id FROM pdu WHERE tr_id LIKE '$MARKER%'); DELETE FROM pdu WHERE tr_id LIKE '$MARKER%';" >/dev/null 2>&1 || true
    if [ -n "$TID" ]; then
        provider "DELETE FROM threads WHERE _id=$TID;" >/dev/null 2>&1 || true
        sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE provider_thread_id=$TID OR address IN ('$SENDER','$OTHER'));" >/dev/null 2>&1 || true
        sql "DELETE FROM conversations WHERE provider_thread_id=$TID OR address IN ('$SENDER','$OTHER');" >/dev/null 2>&1 || true
    fi
    provider "DELETE FROM canonical_addresses WHERE address IN ('$SENDER','$OTHER');" >/dev/null 2>&1 || true
    sql "DELETE FROM message_provider_ids WHERE message_id NOT IN (SELECT id FROM messages);" >/dev/null 2>&1 || true
    sql "DELETE FROM participants WHERE normalized_destination IN ('$SENDER','$OTHER');" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS; do
    adb_ shell pm grant "$PKG" android.permission."$p" 2>/dev/null
done

resync() {
    adb_ shell am force-stop "$PKG"; sleep 1
    adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 5
}
reactions_of() { sql "SELECT reactions FROM messages WHERE body='$1';" | tr -d '\r'; }
notice_stored() { sql "SELECT COUNT(*) FROM messages WHERE body='$1';" | tr -d '\r'; }
wait_reactions() {
    local i got
    for i in $(seq 1 10); do
        got=$(reactions_of "$1")
        [ "$got" = "$2" ] && return 0
        sleep 1
    done
    echo "  last reactions for '$1': '$got'" >&2
    return 1
}
provider_insert_mms() { # tr suffix, date, body
    local tr="${MARKER}$1"
    provider "INSERT INTO pdu(thread_id,date,msg_box,m_type,read,sub_id,tr_id) VALUES($TID,$2,1,132,1,-1,'$tr');"
    local pid
    pid=$(provider "SELECT _id FROM pdu WHERE tr_id='$tr';")
    provider "INSERT INTO addr(msg_id,address,type,charset) VALUES($pid,'$SENDER',137,106); INSERT INTO part(mid,ct,text,chset) VALUES($pid,'text/plain','$3',106);"
}

info "Seed a group MMS thread with a target and a Google reaction notice"
provider "INSERT INTO canonical_addresses(address) VALUES('$SENDER'); INSERT INTO canonical_addresses(address) VALUES('$OTHER');"
SID=$(provider "SELECT _id FROM canonical_addresses WHERE address='$SENDER';")
OID=$(provider "SELECT _id FROM canonical_addresses WHERE address='$OTHER';")
RIDS="$SID $OID"
provider "INSERT INTO threads(recipient_ids,date,snippet,read,archived) VALUES('$RIDS',$TS,'$TARGET',0,0);"
TID=$(provider "SELECT _id FROM threads WHERE recipient_ids='$RIDS' ORDER BY _id DESC LIMIT 1;")
provider_insert_mms "target" "$TS" "$TARGET"
provider_insert_mms "add" "$((TS + 5000))" "$NOTICE"

resync
if wait_reactions "$TARGET" "👍:1"; then ok "group 👍 applied to the quoted message"; else bad "group 👍 was not applied"; fi
if [ "$(notice_stored "$NOTICE")" = "0" ]; then ok "group notice did not become a bubble"; else bad "group notice was stored as a bubble"; fi
if [ "$(sql "SELECT COUNT(*) FROM conversations WHERE provider_thread_id=$TID;" | tr -d '\r')" = "1" ]; then
    ok "reaction landed in the provider group thread"
else
    bad "reaction did not land in the provider group thread"
fi

info "A second sync must not apply the same MMS reaction again"
resync
if wait_reactions "$TARGET" "👍:1"; then ok "group reaction is idempotent across syncs"; else bad "group reaction duplicated or disappeared"; fi
if [ "$(notice_stored "$NOTICE")" = "0" ]; then ok "consumed MMS notice stays out of the chat"; else bad "consumed MMS notice reappeared"; fi

info "An old stored group reaction bubble is folded into its target"
adb_ shell am force-stop "$PKG"; sleep 1
sql "UPDATE messages SET reactions='' WHERE body='$TARGET';"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport,sys_id) SELECT id,'$NOTICE',$((TS + 6000)),0,'received','text','','mms',0 FROM conversations WHERE provider_thread_id=$TID;"
adb_ shell "run-as $PKG sed -i '/reaction_notice_repair_v2_done/d' shared_prefs/messages_settings.xml" >/dev/null 2>&1 || true
resync
if wait_reactions "$TARGET" "👍:1"; then ok "old stored group notice applied to target"; else bad "old stored group notice was not applied"; fi
if [ "$(notice_stored "$NOTICE")" = "0" ]; then ok "old stored group notice bubble removed"; else bad "old stored group notice bubble remained"; fi

info "Group removal notice removes the reaction"
provider_insert_mms "remove" "$((TS + 10000))" "$REMOVE"
resync
if wait_reactions "$TARGET" ""; then ok "group 👍 removed by removal notice"; else bad "group 👍 was not removed"; fi
if [ "$(notice_stored "$REMOVE")" = "0" ]; then ok "group removal notice did not become a bubble"; else bad "group removal notice was stored as a bubble"; fi

echo ""
info "Results: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
