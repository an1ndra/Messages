#!/usr/bin/env bash
# Issue #711: Google Messages sends SMS reactions as an emoji + quoted snippet
# padded with hair spaces and zero-width spaces. Incoming notices must land as
# a reaction chip on the target message, not stay as a separate bubble, and
# existing SMS/MMS rows must be untouched.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

sql() { echo "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db"; }

HAIR=$'\u200a'; ZW=$'\u200b'; ZWNJ=$'\u200c'; LQ=$'\u201c'; RQ=$'\u201d'

NUM="+15550007111"
STAMP=$(date +%s)
T1="google food target $STAMP"
T2="google remove target $STAMP"
SMS_KEEP="existing sms $STAMP"
MMS_KEEP="existing mms $STAMP"
TS=$(( STAMP * 1000 ))

cleanup() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');"
    sql "DELETE FROM conversations WHERE address='$NUM';"
}
trap cleanup EXIT

adb_su "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1
for p in READ_SMS RECEIVE_SMS SEND_SMS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" android.permission."$p" 2>/dev/null
done

INJECT_DIR="$(dirname "$0")/lib/inject-sms"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_ROOT" ]; then
    for candidate in "$HOME/android" "$HOME/Android/sdk" "$HOME/Android/sdk-secondary"; do
        [ -f "$candidate/platforms/android-33/android.jar" ] && SDK_ROOT="$candidate" && break
    done
fi

build_injector() {
    local dex="$TMP/inject.dex" src="$INJECT_DIR/InjectSms.java"
    if [ -f "$dex" ] && [ "$dex" -nt "$src" ]; then return 0; fi
    local aj="$SDK_ROOT/platforms/android-33/android.jar"
    local d8
    d8=$(ls -d "$SDK_ROOT"/build-tools/*/d8 2>/dev/null | sort -V | tail -1)
    [ -f "$aj" ] && [ -x "$d8" ] || return 1
    local work="$TMP/inject-src"
    rm -rf "$work"; mkdir -p "$work"
    cp "$src" "$work/" || return 1
    ( cd "$work" \
        && javac -source 8 -target 8 -bootclasspath "$aj" -d . InjectSms.java >/dev/null 2>&1 \
        && "$d8" --lib "$aj" --output . InjectSms.class >/dev/null 2>&1 ) || return 1
    cp "$work/classes.dex" "$dex" || return 1
    adb_ push "$dex" /data/local/tmp/inject.dex >/dev/null || return 1
}

inject_sms() {
    build_injector || return 1
    local pdu
    pdu=$(python3 "$INJECT_DIR/pdu.py" "$NUM" "$1" --ucs2) || return 1
    adb_ shell "su -c 'CLASSPATH=/data/local/tmp/inject.dex app_process /system/bin InjectSms $pdu $PKG'" >/dev/null 2>&1
}

reactions_of() { sql "SELECT reactions FROM messages WHERE body='$1';" | tr -d '\r'; }
wait_reactions() { # body, expected
    local i got
    for i in $(seq 1 8); do
        got=$(reactions_of "$1")
        [ "$got" = "$2" ] && return 0
        sleep 1
    done
    echo "  last reactions for '$1': '$got'" >&2
    return 1
}
notice_stored() { sql "SELECT COUNT(*) FROM messages WHERE body='$1';" | tr -d '\r'; }
row_count() { sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" | tr -d '\r'; }
media_type_of() { sql "SELECT media_type FROM messages WHERE body='$1';" | tr -d '\r'; }

info "Seed target messages plus existing SMS/MMS rows"
cleanup
sql "INSERT INTO conversations(address,name,snippet,timestamp,last_is_me) VALUES('$NUM','GoogleReactions','$T1',$TS,0);"
for body in "$T1" "$T2"; do
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'$body',$TS,0,'received','text' FROM conversations WHERE address='$NUM';"
done
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'$SMS_KEEP',$((TS + 1)),0,'received','text' FROM conversations WHERE address='$NUM';"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri) SELECT id,'$MMS_KEEP',$((TS + 2)),0,'received','image','content://media/external/images/media/1' FROM conversations WHERE address='$NUM';"
BEFORE_COUNT=$(row_count)
if [ "$BEFORE_COUNT" = "4" ]; then ok "seeded 4 existing rows"; else bad "seed count was '$BEFORE_COUNT'"; fi

adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 4

info "Live Google add: hair spaces + zero-width spaces + curly quotes"
NOTICE="${HAIR}${ZW}👍${ZW} to ${LQ}${HAIR}${T1}${HAIR}${RQ}${HAIR}"
inject_sms "$NOTICE" || { bad "could not inject the Google notice"; exit 1; }
if wait_reactions "$T1" "👍:1"; then ok "👍 applied to the quoted message"; else bad "👍 was not applied"; fi
if [ "$(notice_stored "$NOTICE")" = "0" ]; then ok "notice did not become a bubble"; else bad "notice was stored as a bubble"; fi

info "Live Google removal: Removed <emoji> from <curly-quoted snippet>"
REMOVE="${HAIR}Removed ${ZWNJ}👍${ZWNJ} from ${LQ}${HAIR}${T1}${HAIR}${RQ}${HAIR}"
inject_sms "$REMOVE" || { bad "could not inject the removal notice"; exit 1; }
if wait_reactions "$T1" ""; then ok "👍 removed from the quoted message"; else bad "👍 was not removed"; fi
if [ "$(notice_stored "$REMOVE")" = "0" ]; then ok "removal did not become a bubble"; else bad "removal was stored as a bubble"; fi

info "Live removal of a reaction that was there before"
inject_sms "${HAIR}${ZW}❤️${ZW} to ${LQ}${HAIR}${T2}${HAIR}${RQ}${HAIR}" || { bad "could not inject the heart notice"; exit 1; }
if wait_reactions "$T2" "❤️:1"; then ok "❤️ applied"; else bad "❤️ was not applied"; fi
inject_sms "Removed ${ZWNJ}❤️${ZWNJ} from ${LQ}${HAIR}${T2}${HAIR}${RQ}${HAIR}" || { bad "could not inject the heart removal"; exit 1; }
if wait_reactions "$T2" ""; then ok "❤️ removed"; else bad "❤️ was not removed"; fi

info "Existing SMS/MMS rows are untouched"
AFTER_COUNT=$(row_count)
if [ "$AFTER_COUNT" = "$BEFORE_COUNT" ]; then ok "row count unchanged ($BEFORE_COUNT)"; else bad "row count changed $BEFORE_COUNT -> $AFTER_COUNT"; fi
if [ "$(notice_stored "$SMS_KEEP")" = "1" ]; then ok "existing SMS survived"; else bad "existing SMS missing"; fi
if [ "$(notice_stored "$MMS_KEEP")" = "1" ] && [ "$(media_type_of "$MMS_KEEP")" = "image" ]; then
    ok "existing MMS survived with media_type=image"
else
    bad "existing MMS changed or missing"
fi

echo ""
info "Results: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
