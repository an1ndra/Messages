#!/usr/bin/env bash
# Regression: launching with saved chats must not flash the empty-inbox prompt
# while the conversations flow emits its initial empty value.
#
# Seeds one conversation, cold-launches, and waits for the InboxLoad log (the
# build that waits for the Room emission logs a positive conversation count).
# The InboxEmpty marker must never be logged during the launch.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="flash$(date +%s)$$"
NUM="+1555698${MARK: -4}"
BODY="flash test $MARK"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a conversation"
cleanup
TS=$(date +%s000)
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$BODY',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
if [ -z "$CID" ]; then
    bad "could not seed the conversation"; exit 1
fi
sql "INSERT INTO messages(conversation_id,body,timestamp,status) VALUES($CID,'$BODY',$TS,'received');" >/dev/null 2>&1
ok "seeded a conversation"

info "Cold launch with existing chats"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -W -n "$ACT" >/dev/null 2>&1

LINE=""
for _ in $(seq 1 20); do
    LINE=$(adb_ logcat -d -s InboxLoad:D 2>/dev/null | grep "InboxLoad" | tail -1 | tr -d '\r')
    [ -n "$LINE" ] && break
    sleep 0.25
done
echo "  $LINE"
if echo "$LINE" | grep -qE "loaded conversations=[1-9]"; then
    ok "list loaded with conversations after waiting for the emission"
else
    bad "no positive InboxLoad line (got '${LINE:-none}')"
fi

if adb_ logcat -d -s InboxEmpty:D 2>/dev/null | grep -q "InboxEmpty"; then
    bad "empty-state illustration was shown during launch"
else
    ok "empty-state illustration was not shown"
fi

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
