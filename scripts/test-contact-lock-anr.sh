#!/usr/bin/env bash
# #640: the background contact-name refresh must not block the main thread.
#
# refreshContactNames() resolves every conversation address through the
# Contacts provider on a background thread. When that thread held the
# ContactNameCache monitor across its queries, opening a group chat on the
# main thread (ChatScreen resolves the sender name during composition)
# queued behind it and the UI froze into an input ANR - 5 of 6 ANRs in the
# reporter's traces show exactly that stack.
#
# To make the provider deterministically slow, this script SIGSTOPs the
# Contacts provider process before launch: the batch thread's first query
# then never answers while it holds (pre-fix) or does not hold (fixed) the
# cache lock. Opening the seeded group chat then either blocks the main
# thread on that lock (FAIL: "waiting to lock" in its stack) or in its own
# binder query (PASS). Thread stacks are taken with debuggerd while the
# provider is still stopped, so no ANR-dialog timing is involved. The
# provider is always resumed via trap.
set -u
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()   { echo "[PASS] $1"; PASS=$((PASS+1)); }
bad()  { echo "[FAIL] $1"; FAIL=$((FAIL+1)); }
note() { echo "[NOTE] $1"; }

SEED_COUNT="${SEED_COUNT:-60}"
SEED_MIN="${SEED_MIN:-40}"
MARKER="lock640-$(date +%s)-$$"
ACORE_PID=""
GID=""
STOPPED=0

app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    if [ -n "$ACORE_PID" ] && [ "$STOPPED" = 1 ]; then
        adb_su "kill -CONT $ACORE_PID" >/dev/null 2>&1 || true
    fi
    if [ -n "$GID" ]; then
        app_sql "DELETE FROM messages WHERE conversation_id=$GID AND body LIKE '%$MARKER%';" >/dev/null 2>&1 || true
        app_sql "DELETE FROM conversation_recipients WHERE conversation_id=$GID;" >/dev/null 2>&1 || true
        app_sql "DELETE FROM conversations WHERE id=$GID;" >/dev/null 2>&1 || true
    fi
    adb_ shell content delete --uri content://sms --where "body LIKE '%$MARKER%'" >/dev/null 2>&1 || true
    adb_su "cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging" >/dev/null 2>&1 || true
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Install debug APK if built, take the SMS role"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
if [ -f "$APK" ]; then
    adb_ install -r "$APK" >/dev/null 2>&1 || note "install failed, using installed app"
fi
adb_su "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1 \
    || adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed $SEED_COUNT conversations from distinct numbers"
for i in $(seq 1 "$SEED_COUNT"); do
    NUM=$(printf '+1555765%04d' "$i")
    adb_ emu sms send "$NUM" "seed $MARKER $i" >/dev/null 2>&1
done
# Emulator SMS delivery is async and drops under flood, so poll until
# enough of this run's seeded messages have actually landed by marker
# (counting distinct addresses would pass instantly on stale rows from
# earlier runs still sitting in the provider).
SEEDED=0
for _ in $(seq 1 40); do
    SEEDED=$(adb_ shell content query --uri content://sms --projection body 2>/dev/null \
        | grep -cF "$MARKER" | tr -d ' ')
    [ "${SEEDED:-0}" -ge "$SEED_MIN" ] && break
    sleep 3
done
if [ "${SEEDED:-0}" -ge "$SEED_MIN" ]; then
    ok "seeded $SEEDED sender conversations"
else
    bad "seeding failed (only $SEEDED seeded messages landed)"
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi

info "Warm launch: import conversations, capture newest row position"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
if wait_for_text "$MARKER" 25; then
    ok "conversation list shows seeded rows"
else
    bad "seeded conversations never appeared in the list"
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi
ROW=$(center_of_contains "$MARKER") || ROW=""
if [ -n "$ROW" ]; then
    ok "newest row at ($ROW)"
else
    bad "could not locate seeded row for tap coordinates"
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 1

info "Seed a group conversation directly in the app DB"
# The chat screen only resolves a sender name on the main thread for group
# messages (ChatScreen senderName), so a 1:1 chat cannot trigger the #640
# block; the group row below can.
MEMBER_A="+15557650001"
MEMBER_B="+15557650002"
GROUP_TS=$(( $(adb_ shell date +%s 2>/dev/null | tr -d '\r') * 1000 ))
GROUP_NAME="$MARKER group"
app_sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me) VALUES('$MEMBER_A, $MEMBER_B','$GROUP_NAME','group seed $MARKER',$GROUP_TS,1,0);"
GID=$(app_sql "SELECT id FROM conversations WHERE name='$GROUP_NAME';" | tr -d ' ')
if [ -z "$GID" ]; then
    bad "group conversation insert failed"
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi
app_sql "INSERT INTO conversation_recipients(conversation_id,address) VALUES($GID,'$MEMBER_A'),($GID,'$MEMBER_B');"
app_sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,transport,address) VALUES($GID,'group seed $MARKER',$GROUP_TS,0,'received','text','sms','$MEMBER_A');"
ok "group conversation $GID seeded in the app DB"

adb_ shell am start -n "$ACT" >/dev/null 2>&1
if wait_for_text "group seed $MARKER" 15; then
    ok "group row visible in the list"
    ROW=$(center_of_contains "group seed $MARKER") || ROW=""
fi
if [ -z "$ROW" ]; then
    bad "could not locate group row for tap coordinates"
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 1

ACORE_PID=$(adb_ shell pidof android.process.acore 2>/dev/null | tr -d '\r' | awk '{print $1}')
if [ -z "$ACORE_PID" ]; then
    bad "contacts provider process (android.process.acore) not found"
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi

info "Stop Contacts provider, cold launch, open the group chat"
adb_su "kill -STOP $ACORE_PID" >/dev/null 2>&1 && STOPPED=1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4
# The group row is the newest conversation, so the captured position is
# the top row on this cold launch too. Opening it composes the incoming
# group message, whose sender name resolves on the main thread.
adb_ shell input tap $ROW >/dev/null 2>&1 || true
sleep 3

APP_PID=$(adb_ shell pidof "$PKG" 2>/dev/null | tr -d '\r' | awk '{print $1}')
if [ -z "$APP_PID" ]; then
    bad "app process not running during the scenario"
    adb_su "kill -CONT $ACORE_PID" >/dev/null 2>&1 && STOPPED=0
    echo "Result: $PASS passed, $FAIL failed"; exit 1
fi
adb_su "debuggerd $APP_PID" > "$TMP/threads.txt" 2>/dev/null || true
# debuggerd native dumps list the main thread (tid == pid) first, one
# "pid:" section per thread. A main thread frozen on the cache monitor
# shows art::Monitor::MonitorEnter under ContactNameCache.getOrResolve;
# a fixed build instead shows its own provider query there.
awk '/^pid:/{c++} c==1{print} c==2{exit}' "$TMP/threads.txt" > "$TMP/anr-main.txt"
info "main thread during the stopped-provider window:"
head -14 "$TMP/anr-main.txt" | sed 's/^/[main] /'
if ! grep -qF 'ContactNameCache.getOrResolve' "$TMP/anr-main.txt" 2>/dev/null; then
    bad "main thread never entered the contact lookup during the window (scenario inconclusive)"
elif grep -qE 'MonitorEnter|artLockObjectFromCode' "$TMP/anr-main.txt" 2>/dev/null; then
    bad "main thread blocked entering ContactNameCache during provider queries (#640)"
else
    ok "main thread not blocked on the contact lock"
fi

adb_su "kill -CONT $ACORE_PID" >/dev/null 2>&1 && STOPPED=0
sleep 2

if wait_for_text "$MARKER" 12; then
    ok "app responsive again after the provider resumed"
else
    bad "app still unresponsive after the provider resumed"
fi

echo "Result: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
