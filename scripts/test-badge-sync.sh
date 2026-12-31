#!/usr/bin/env bash
# The badge has to describe the database, not just the last message (#604).
#
# The launcher icon badge is the sum of the `number` on the app's live
# notifications, so before this fix a thread with unread messages and no card
# counted for nothing:
#   * a restore brings back threads that never had a card on this phone,
#   * force-stopping the app (or any cleaner that does it) leaves Android
#     cancelling its notifications, and nothing re-posted them until the next
#     reboot or update.
#
# This covers the cold-start pass: cards the OS removed come back with their
# conversation's full unread count, a card the user swiped stays gone, and a
# genuinely newer message still posts.
#
# Fails on the pre-fix build: after the force-stop the shade stays empty.
#
# Run: scripts/test-badge-sync.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

MARK="sync$(date +%s)$$"
A="+1555994${MARK: -3}"
B="+1555995${MARK: -3}"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r' && return 0
    adb_ shell "su -c \"sqlite3 /data/data/$PKG/databases/messages.db \\\"$1\\\"\"" 2>/dev/null | tr -d '\r' || true
}
id_for() { db_sql "SELECT id FROM conversations WHERE address='$1';" | tr -d '\r\n'; }
unread_for() { db_sql "SELECT unread_count FROM conversations WHERE address='$1';" | tr -d '\r\n'; }

# The number one specific notification carries, which is what the launcher sums.
number_for_id() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' | awk -v want="$1" -v pkg="$PKG" '
        /NotificationRecord\(/ { i=($0 ~ ("pkg=" pkg)); if (i) { match($0, /id=[0-9-]+/); id=substr($0, RSTART+3, RLENGTH-3) } }
        i && id == want && /^[[:space:]]+number=/ { gsub(/[^0-9]/, "", $0); print $0; exit }
    '
}
live_ids() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' \
        | grep -oE "NotificationRecord\(.*pkg=$PKG.*id=[0-9-]+" | grep -oE "id=[0-9-]+" \
        | cut -d= -f2 | sort -u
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
await_gone() {   # address
    local i
    for i in $(seq 1 15); do
        [ -z "$(number_for_id "$(id_for "$1")")" ] && return 0
        sleep 1
    done
    return 1
}
card_center() {   # first shade card whose text contains the needle
    dump_ui || return 1
    python3 - "$1" <<'PY'
import re, sys
needle = sys.argv[1]
s = open('/tmp/opencode/messages-tests/ui.xml', encoding='utf-8', errors='replace').read()
for m in re.finditer(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s):
    if needle in m.group(1):
        x1, y1, x2, y2 = map(int, m.groups()[1:])
        if x2 > x1 and y2 > y1:
            print((x1 + x2) // 2, (y1 + y2) // 2)
            raise SystemExit
PY
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db_sql "DELETE FROM messages WHERE conversation_id IN
            (SELECT id FROM conversations WHERE address IN ('$A','$B'));
            DELETE FROM conversations WHERE address IN ('$A','$B');
            DELETE FROM participants WHERE normalized_destination IN ('$A','$B');" >/dev/null 2>&1 || true
    adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell cmd notification set_bubbles "$PKG" 0 >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
for id in $(live_ids); do
    adb_ shell cmd notification cancel "$PKG" "$id" tag 0 >/dev/null 2>&1
done
adb_ shell logcat -b crash -c >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
adb_ shell input keyevent KEYCODE_HOME >/dev/null 2>&1
sleep 2

info "Seed real arrivals: two unread from A, one from B"
adb_ emu sms send "$A" "sync probe one $MARK" >/dev/null 2>&1
sleep 5
adb_ emu sms send "$A" "sync probe two $MARK" >/dev/null 2>&1
sleep 5
adb_ emu sms send "$B" "sync probe $MARK" >/dev/null 2>&1
sleep 6
[ "$(unread_for "$A")" = "2" ] && [ "$(unread_for "$B")" = "1" ] \
    && pass "the database holds A=2 and B=1 unread" \
    || fail "seed left A='$(unread_for "$A")' B='$(unread_for "$B")' (expected 2 and 1)"
await_badges "$A=2" "$B=1" \
    && pass "the arriving messages posted A=2 and B=1" \
    || fail "the shade did not carry A=2 and B=1 before the wipe"

info "The OS empties the shade (force-stop does this) and a cold start restores it"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 2
[ -z "$(number_for_id "$(id_for "$A")")" ] \
    && pass "the force-stop removed A's card, as an OS kill would" \
    || fail "A's card survived the force-stop"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
if await_badges "$A=2" "$B=1"; then
    pass "the cold start re-posted A=2 and B=1 from the database"
else
    fail "after the cold start the shade holds A='$(number_for_id "$(id_for "$A")")' B='$(number_for_id "$(id_for "$B")")' (expected 2 and 1)"
fi

info "A card the user swiped stays gone"
adb_ shell cmd statusbar expand-notifications >/dev/null 2>&1
sleep 3
card=$(card_center "$MARK")
if [ -n "$card" ]; then
    set -- $card
    adb_ shell input swipe $(( $1 + 250 )) $2 $(( $1 - 500 )) $2 300 >/dev/null 2>&1
else
    adb_ shell input swipe 900 700 100 700 300 >/dev/null 2>&1
fi
sleep 3
adb_ shell input keyevent 4 >/dev/null 2>&1
adb_ shell cmd statusbar collapse >/dev/null 2>&1
sleep 2
# Which of the two cards the swipe caught depends on the shade's order; the
# assertion only needs one of them to have been dismissed.
DISMISSED=""
if await_gone "$A"; then DISMISSED="$A"; elif await_gone "$B"; then DISMISSED="$B"; fi
[ -n "$DISMISSED" ] \
    && pass "a card was dismissed from the shade ($DISMISSED)" \
    || fail "the swipe did not dismiss either card"
if [ -n "$DISMISSED" ]; then
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sleep 1
    adb_ shell am start -n "$ACT" >/dev/null 2>&1
    sleep 10
    if await_gone "$DISMISSED"; then
        pass "the dismissed card was not resurrected by the cold start"
    else
        fail "the cold start brought back a notification the user dismissed (#345)"
    fi
fi

info "A genuinely newer message still posts after the dismissal"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ emu sms send "$A" "after dismiss $MARK" >/dev/null 2>&1
sleep 8
UA=$(unread_for "$A")
if [ -n "$(number_for_id "$(id_for "$A")")" ] && [ "$(number_for_id "$(id_for "$A")")" = "$UA" ]; then
    pass "the new message posted A=$UA"
else
    fail "A did not post its new count (shade='$(number_for_id "$(id_for "$A")")', db='$UA')"
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail 'app crashed during the badge sync regression'
else
    pass 'no crashes'
fi

printf '\nPASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
