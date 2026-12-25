#!/usr/bin/env bash
# Regression: reply nudges are gone (#604 follow-up).
#
# The feature had no user request behind it, its Google Messages counterpart was
# dropped, and it produced reminders for months-old threads. What must not come
# back:
#   * a nudge card in the shade,
#   * the messages_nudge channel,
#   * the worker job, even when the old preference is still set on the device.
#
# The thread here is exactly what the old rule nudged: read (unread_count=0),
# unanswered (last_is_me=0), two days old. The old preference is seeded on
# purpose, so a surviving implementation would post within the wait.
#
# Run: scripts/test-reply-nudge-removed.sh   (emulator-5558)
set -uo pipefail
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }

RUN=$(date +%s)
NUM="+1555444$(( (RUN % 9000) + 1000 ))"
BODY="nudge removal probe"
PREFS="shared_prefs/messages_settings.xml"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
    adb_ shell "run-as $PKG sed -i '/reply_nudge_enabled/d' $PREFS" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a read, unanswered, two-day-old thread"
NOW=$(date +%s)000
OLD=$(( NOW - 2 * 86400000 ))
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me)
     VALUES('$NUM','Nudge Probe','$BODY',$OLD,0,0);" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -n "$CID" ] || { fail "could not seed the conversation"; exit 1; }
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status)
     VALUES($CID,'$BODY',$OLD,0,'received');" >/dev/null
pass "seeded a thread the old rule would have nudged"

info "Seed the old preference on purpose"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 3
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ exec-out run-as "$PKG" cat "$PREFS" > "$TMP/nudge-prefs.xml" 2>/dev/null || true
python3 - "$TMP/nudge-prefs.xml" <<'PY'
import sys
p = sys.argv[1]
try:
    s = open(p).read()
except FileNotFoundError:
    s = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
if "reply_nudge_enabled" not in s:
    s = s.replace("<map>", '<map>\n    <boolean name="reply_nudge_enabled" value="true" />', 1)
open(p, "w").write(s)
PY
adb_ push "$TMP/nudge-prefs.xml" /data/local/tmp/nudge-prefs.xml >/dev/null 2>&1
adb_ shell "run-as $PKG cp /data/local/tmp/nudge-prefs.xml $PREFS" >/dev/null 2>&1
if adb_ exec-out run-as "$PKG" cat "$PREFS" 2>/dev/null | grep -q 'reply_nudge_enabled" value="true'; then
    pass "the old switch is on, so a surviving feature would post"
else
    fail "could not seed the old reply_nudge_enabled preference"
fi

info "Launch and give a surviving worker time to post"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 20
LIVE=$(adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r')

N=$(grep -c "tag=nudge" <<< "$LIVE")
[ "$N" = "0" ] \
    && pass "no nudge card was posted" \
    || fail "$N nudge card(s) were posted"

# Android keeps a deleted channel as a tombstone (mDeleted=true); only an
# active one would show mDeleted=false.
C=$(grep "messages_nudge" <<< "$LIVE" | grep -c "mDeleted=false")
[ "$C" = "0" ] \
    && pass "the messages_nudge channel is gone" \
    || fail "the messages_nudge channel still exists"

if grep -q "Reply to $NUM?" <<< "$LIVE"; then
    fail "a 'Reply to' card for the old thread is in the shade"
else
    pass "no 'Reply to' card for the old thread"
fi

ALIVE=$(adb_ shell dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity | grep -c "$PKG")
[ "$ALIVE" = "1" ] && pass "the app is running" || fail "the app did not survive the launch"

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "the app crashed during the nudge-removal check"
else
    pass "no crashes"
fi

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
