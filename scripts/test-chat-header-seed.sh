#!/usr/bin/env bash
# Opening a chat from the list must paint the real toolbar on the first frame.
#
# Reported: opening a group showed a placeholder silhouette and no title for a
# moment, then swapped to the group's avatar and name. The chat started with no
# conversation and waited for the by-id flow, which answers on the IO
# dispatcher; the list already has the row, so the chat now seeds from it.
#
# The app reports what the first frame had, because a one-frame swap cannot be
# caught from a UI dump:
#
#   ChatHeader: conversation=<id> seeded=<true|false>
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

STAMP=$(date +%s)
ADDRESS_A="+1555991$(printf '%04d' $(( STAMP % 10000 )))"
ADDRESS_B="+1555992$(printf '%04d' $(( STAMP % 10000 )))"
TITLE="Header probe group $STAMP"
CONVO=""

adb_ shell "run-as '$PKG' true" >/dev/null 2>&1 || {
    printf 'The installed %s is not debuggable; this script seeds its database via run-as.\n' "$PKG"
    exit 1
}
app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ -n "$CONVO" ]; then
        app_sql "DELETE FROM messages WHERE conversation_id=$CONVO;
                 DELETE FROM conversation_recipients WHERE conversation_id=$CONVO;
                 DELETE FROM conversations WHERE id=$CONVO;" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

info "Fixture: one group conversation at the top of the list"
app_sql "INSERT OR REPLACE INTO conversations(address,name,snippet,timestamp,unread_count,group_title)
         VALUES('$ADDRESS_A','$TITLE','header probe',${STAMP}000,0,'$TITLE');" >/dev/null 2>&1
CONVO=$(app_sql "SELECT id FROM conversations WHERE address='$ADDRESS_A';")
[ -n "$CONVO" ] || { fail 'could not seed the conversation'; exit 1; }
app_sql "INSERT OR IGNORE INTO conversation_recipients(conversation_id,address) VALUES($CONVO,'$ADDRESS_A');
         INSERT OR IGNORE INTO conversation_recipients(conversation_id,address) VALUES($CONVO,'$ADDRESS_B');
         INSERT INTO messages(conversation_id,body,timestamp,is_me,status)
         VALUES($CONVO,'header probe',${STAMP}000,0,'received');" >/dev/null 2>&1
if [ "$(app_sql "SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=$CONVO;")" = "2" ]; then
    pass 'the conversation has two recipients'
else
    fail 'could not seed two recipients'
    exit 1
fi

info "Open it from the list, as a user does"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -b main -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1

OPENED=0
TAP_AT=""
for _ in $(seq 1 15); do
    if TAP_AT=$(center_of_contains "$TITLE"); then
        OPENED=1
        break
    fi
    sleep 1
done
if [ "$OPENED" = "1" ]; then
    adb_ shell input tap $TAP_AT
    sleep 2
else
    fail 'the seeded row never appeared in the list'
fi

SEED=""
for _ in $(seq 1 10); do
    SEED=$(adb_ logcat -d -s ChatHeader:D 2>/dev/null | tr -d '\r' \
        | grep -E "conversation=$CONVO seeded=" | tail -1)
    [ -n "$SEED" ] && break
    sleep 1
done
if [ -z "$SEED" ]; then
    fail 'the chat never reported its first frame'
elif printf '%s' "$SEED" | grep -q 'seeded=true'; then
    pass "the toolbar painted the conversation on the first frame"
else
    fail "the toolbar started empty: $(printf '%s' "$SEED" | sed 's/^.*ChatHeader: //')"
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
