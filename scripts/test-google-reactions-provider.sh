#!/usr/bin/env bash
# Issue #711 follow-up: when Google Messages is the default SMS app, reaction
# notices reach this app through content://sms (provider sync), not through the
# SMS broadcast receiver. The provider importer must apply them to the quoted
# message instead of storing a separate bubble, and notices already stored by
# older builds must be folded into their target once.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

sql() { echo "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db"; }

HAIR=$'\u200a'; ZW=$'\u200b'; ZWNJ=$'\u200c'; LQ=$'\u201c'; RQ=$'\u201d'

NUM="+15550007222"
STAMP=$(date +%s)
TARGET="provider reaction target $STAMP"
OLD_TARGET="provider old target $STAMP"
TS=$(( STAMP * 1000 ))

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM sms WHERE address='$NUM';" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');"
    sql "DELETE FROM message_provider_ids WHERE message_id NOT IN (SELECT id FROM messages);"
    sql "DELETE FROM conversations WHERE address='$NUM';"
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
for p in READ_SMS RECEIVE_SMS SEND_SMS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" android.permission."$p" 2>/dev/null
done

provider_insert() { # body, date_ms
    provider "INSERT INTO sms(address,body,date,type,read) VALUES('$NUM','$1',$2,1,1);" >/dev/null
}
reactions_of() { sql "SELECT reactions FROM messages WHERE body='$1';" | tr -d '\r'; }
notice_stored() { sql "SELECT COUNT(*) FROM messages WHERE body LIKE '%$2%' AND body LIKE '%$STAMP%';" | tr -d '\r'; }
wait_reactions() { # body, expected
    local i got
    for i in $(seq 1 12); do
        got=$(reactions_of "$1")
        [ "$got" = "$2" ] && return 0
        sleep 1
    done
    echo "  last reactions for '$1': '$got'" >&2
    return 1
}
resync() {
    adb_ shell am force-stop "$PKG"; sleep 1
    adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 4
}

[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
provider() { adb_ shell "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }

info "Seed target through the system provider (Google Messages default path)"
cleanup
provider_insert "$TARGET" "$TS"
provider_insert "$OLD_TARGET" "$((TS + 1))"
resync
if [ "$(sql "SELECT COUNT(*) FROM messages WHERE body='$TARGET';" | tr -d '\r')" = "1" ]; then
    ok "provider SMS imported"
else
    bad "provider SMS was not imported"
fi

info "Provider add notice is applied, not stored as a bubble"
NOTICE="${HAIR}${ZW}👍${ZW} to ${LQ}${HAIR}${TARGET}${HAIR}${RQ}${HAIR}"
provider_insert "$NOTICE" "$((TS + 2))"
resync
if wait_reactions "$TARGET" "👍:1"; then ok "👍 applied from provider row"; else bad "👍 was not applied from provider row"; fi
if [ "$(notice_stored "$TARGET" "👍")" = "0" ]; then ok "provider notice did not become a bubble"; else bad "provider notice was stored as a bubble"; fi

info "Provider removal notice removes the reaction"
REMOVE="${HAIR}Removed ${ZWNJ}👍${ZWNJ} from ${LQ}${HAIR}${TARGET}${HAIR}${RQ}${HAIR}"
provider_insert "$REMOVE" "$((TS + 3))"
resync
if wait_reactions "$TARGET" ""; then ok "👍 removed from provider removal"; else bad "👍 was not removed from provider removal"; fi
if [ "$(notice_stored "$TARGET" "Removed")" = "0" ]; then ok "provider removal did not become a bubble"; else bad "provider removal was stored as a bubble"; fi

info "A notice already stored by an older build is folded into its target"
OLD_NOTICE="${HAIR}${ZW}❤️${ZW} to ${LQ}${HAIR}${OLD_TARGET}${HAIR}${RQ}${HAIR}"
adb_ shell am force-stop "$PKG"; sleep 1
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,transport,sys_id) SELECT id,'$OLD_NOTICE',$((TS + 4)),0,'received','text','sms',0 FROM conversations WHERE address='$NUM';"
adb_ shell "run-as $PKG sed -i '/reaction_notice_repair_done/d' shared_prefs/messages_settings.xml" >/dev/null 2>&1 || true
resync
if wait_reactions "$OLD_TARGET" "❤️:1"; then ok "old stored notice applied to target"; else bad "old stored notice was not applied"; fi
if [ "$(notice_stored "$OLD_TARGET" "❤️")" = "0" ]; then ok "old stored notice bubble removed"; else bad "old stored notice bubble remained"; fi

echo ""
info "Results: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
