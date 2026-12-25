#!/usr/bin/env bash
# Regression: a channel whose sound is the system alias must not be deleted
# and recreated on every post (#604, Samsung badge loss).
#
# #535 migrates channels seeded with getDefaultUri() — the symbolic
# content://settings/system/notification_sound pointer shared by every
# channel — to the concrete default sound, by deleting and recreating the
# channel. The platform cancels every live notification on a deleted
# channel, so that migration is only safe if it converges. On Samsung
# getActualDefaultRingtoneUri() returns the settings URI itself, so the
# "replacement" was the alias again: every ensureChannels() (every arrival,
# every cold start) recreated the category channels and wiped their cards,
# leaving the launcher badge showing only the newest arrival while the inbox
# counts stayed right.
#
# This simulates that device: the system default notification sound is set
# to the settings URI, the app is installed fresh so its channels are seeded
# under that condition, and two senders' cards are then required to survive
# a later arrival and a cold start.
#
# Fails on the pre-fix build: the second sender's arrival clears the first
# sender's card, and the cold start leaves the shade empty.
#
# Run: scripts/test-badge-channel-alias.sh   (needs a built debug APK)
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

MARK="alias$(date +%s)$$"
A="+1555966${MARK: -3}"
B="+1555967${MARK: -3}"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
ALIAS="content://settings/system/notification_sound"
CHANNEL="messages_unknown_default"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r' && return 0
    adb_ shell "su -c \"sqlite3 /data/data/$PKG/databases/messages.db \\\"$1\\\"\"" 2>/dev/null | tr -d '\r' || true
}
id_for() { db_sql "SELECT id FROM conversations WHERE address='$1';" | tr -d '\r\n'; }
unread_for() { db_sql "SELECT unread_count FROM conversations WHERE address='$1';" | tr -d '\r\n'; }
number_for_id() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' | awk -v want="$1" -v pkg="$PKG" '
        /NotificationRecord\(/ { i=($0 ~ ("pkg=" pkg)); if (i) { match($0, /id=[0-9-]+/); id=substr($0, RSTART+3, RLENGTH-3) } }
        i && id == want && /^[[:space:]]+number=/ { gsub(/[^0-9]/, "", $0); print $0; exit }
    '
}
channel_sound() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' \
        | grep -F "NotificationChannel{mId='$1'" | grep -v "mDeleted=true" | head -1 \
        | grep -oE "mSound=[^,]*" | head -1 | cut -d= -f2-
}
await_badges() {   # pairs of address=number
    local i pair a want n good
    for i in $(seq 1 25); do
        good=yes
        for pair in "$@"; do
            a=${pair%%=*}; want=${pair##*=}
            n=$(number_for_id "$(id_for "$a")")
            [ "$n" = "$want" ] || good=no
        done
        [ "$good" = yes ] && return 0
        sleep 2
    done
    return 1
}

OLD_SOUND=$(adb_ shell settings get system notification_sound 2>/dev/null | tr -d '\r')
cleanup() {
    if [ -n "$OLD_SOUND" ] && [ "$OLD_SOUND" != "null" ]; then
        adb_ shell settings put system notification_sound "$OLD_SOUND" >/dev/null 2>&1 || true
    fi
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db_sql "DELETE FROM messages WHERE conversation_id IN
            (SELECT id FROM conversations WHERE address IN ('$A','$B'));
            DELETE FROM conversations WHERE address IN ('$A','$B');
            DELETE FROM participants WHERE normalized_destination IN ('$A','$B');" >/dev/null 2>&1 || true
    adb_ shell "su -c 'cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging'" \
        >/dev/null 2>&1 || true
}
trap cleanup EXIT

[ -f "$APK" ] || { echo "no APK at $APK — build first (./gradlew assembleDebug)"; exit 1; }

info "Put the device in the Samsung condition and install fresh"
adb_ shell settings put system notification_sound "$ALIAS" >/dev/null 2>&1
NOW=$(adb_ shell settings get system notification_sound 2>/dev/null | tr -d '\r')
[ "$NOW" = "$ALIAS" ] \
    && pass "the system default sound is the settings URI" \
    || fail "could not set notification_sound (got '$NOW'); the Samsung condition is not simulated"

adb_ uninstall "$PKG" >/dev/null 2>&1
adb_ install "$APK" >/dev/null 2>&1 \
    || { fail "installing $APK failed"; exit 1; }
for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell "su -c 'cmd role add-role-holder android.app.role.SMS $PKG'" >/dev/null 2>&1 \
    || adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1
adb_ shell cmd notification set_bubbles "$PKG" 0 >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
adb_ shell logcat -b crash -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 6
adb_ shell input keyevent KEYCODE_HOME >/dev/null 2>&1
sleep 2

SEEDED=$(channel_sound "$CHANNEL")
echo "  $CHANNEL sound: ${SEEDED:-<empty>}"
[ "$SEEDED" = "$ALIAS" ] \
    && pass "the category channel was seeded with the alias (the Samsung condition)" \
    || fail "precondition not met: channel sound is '$SEEDED', expected the alias '$ALIAS'"

info "Two senders arrive; the later arrival must not clear the earlier card"
adb_ emu sms send "$A" "alias probe one $MARK" >/dev/null 2>&1
sleep 5
adb_ emu sms send "$A" "alias probe two $MARK" >/dev/null 2>&1
sleep 5
adb_ emu sms send "$B" "alias probe $MARK" >/dev/null 2>&1
sleep 6
[ "$(unread_for "$A")" = "2" ] && [ "$(unread_for "$B")" = "1" ] \
    && pass "the database holds A=2 and B=1 unread" \
    || fail "seed left A='$(unread_for "$A")' B='$(unread_for "$B")' (expected 2 and 1)"
if await_badges "$A=2" "$B=1"; then
    pass "both cards live after both arrivals (A=2, B=1)"
else
    fail "after B arrived the shade holds A='$(number_for_id "$(id_for "$A")")' B='$(number_for_id "$(id_for "$B")")' (expected 2 and 1) — the channel was recreated under its cards"
fi

info "A cold start must leave both cards standing"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 2
[ -z "$(number_for_id "$(id_for "$A")")" ] \
    && pass "the force-stop removed the cards, as an OS kill would" \
    || fail "A's card survived the force-stop"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 3
adb_ shell input keyevent KEYCODE_HOME >/dev/null 2>&1
if await_badges "$A=2" "$B=1"; then
    pass "the cold start re-posted A=2 and B=1 and they stayed"
else
    fail "after the cold start the shade holds A='$(number_for_id "$(id_for "$A")")' B='$(number_for_id "$(id_for "$B")")' (expected 2 and 1) — the repost was wiped by the channel pass behind it"
fi

info "One more arrival keeps every thread's card"
adb_ emu sms send "$A" "alias probe three $MARK" >/dev/null 2>&1
sleep 6
if await_badges "$A=3" "$B=1"; then
    pass "A=3 and B=1 both live after the third arrival"
else
    fail "after A's third arrival the shade holds A='$(number_for_id "$(id_for "$A")")' B='$(number_for_id "$(id_for "$B")")' (expected 3 and 1)"
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail 'app crashed during the channel-alias regression'
else
    pass 'no crashes'
fi

printf '\nPASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
