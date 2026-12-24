#!/usr/bin/env bash
# Tapping a group's name must open the group, not one member's 1:1 page first.
#
# Reported: from the group chat, tapping the title showed Alex's contact page
# (avatar, number, Call/Contact, Block number) and then swapped to the group
# page. The details screen seeded its recipient list with the conversation's
# primary address, so the first composition thought it was a 1:1; the real list
# arrived from the participant table a moment later.
#
# The app now reports the shape it decided on, because a one-frame swap cannot
# be caught from a UI dump:
#
#   ContactDetails: conversation=<id> recipients=<n> group=<true|false>
#
# A group must never log group=false.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

STAMP=$(date +%s)
ADDRESS_A="+1555987$(printf '%04d' $(( STAMP % 10000 )))"
ADDRESS_B="+1555988$(printf '%04d' $(( STAMP % 10000 )))"
NAME_A="Group probe Alex $STAMP"
NAME_B="Group probe Carlos $STAMP"
CONVO=""

adb_ shell "run-as '$PKG' true" >/dev/null 2>&1 || {
    printf 'The installed %s is not debuggable; this script seeds its database via run-as.\n' "$PKG"
    exit 1
}
app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

# Member rows fall back to formatPhoneNumber() for a number Contacts does not
# know, and that text is not stable across AVDs; a name is.
seed_contact() { # sourceid, display name, number
    adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:groupprobe --bind account_type:s:com.local --bind sourceid:s:$1" >/dev/null
    local rid
    rid=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$1'\"" 2>/dev/null \
        | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1 | tr -d '\r')
    [ -n "$rid" ] || return 1
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$rid --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$2\" --bind data10:i:0" >/dev/null
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$rid --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$3 --bind data2:i:2" >/dev/null
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ -n "$CONVO" ]; then
        app_sql "DELETE FROM messages WHERE conversation_id=$CONVO;
                 DELETE FROM conversation_recipients WHERE conversation_id=$CONVO;
                 DELETE FROM conversations WHERE id=$CONVO;" >/dev/null 2>&1 || true
    fi
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid LIKE 'groupprobe-%'\"" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Fixture: two saved members, one group conversation"
seed_contact "groupprobe-a-$STAMP" "$NAME_A" "$ADDRESS_A" || { fail 'could not seed the first member'; exit 1; }
seed_contact "groupprobe-b-$STAMP" "$NAME_B" "$ADDRESS_B" || { fail 'could not seed the second member'; exit 1; }
app_sql "INSERT OR REPLACE INTO conversations(address,name,snippet,timestamp,unread_count)
         VALUES('$ADDRESS_A','$NAME_A','group probe',${STAMP}000,0);" >/dev/null 2>&1
CONVO=$(app_sql "SELECT id FROM conversations WHERE address='$ADDRESS_A';")
[ -n "$CONVO" ] || { fail 'could not seed the conversation'; exit 1; }
app_sql "INSERT OR IGNORE INTO conversation_recipients(conversation_id,address) VALUES($CONVO,'$ADDRESS_A');
         INSERT OR IGNORE INTO conversation_recipients(conversation_id,address) VALUES($CONVO,'$ADDRESS_B');
         INSERT INTO messages(conversation_id,body,timestamp,is_me,status)
         VALUES($CONVO,'group probe',${STAMP}000,0,'received');" >/dev/null 2>&1
COUNT=$(app_sql "SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=$CONVO;")
if [ "$COUNT" = "2" ]; then
    pass "the conversation has two recipients"
else
    fail "could not seed two recipients (got ${COUNT:-none})"
    exit 1
fi

# The chat header is matched by geometry, not text: it shows the contact name,
# and the row is the clickable node between Back and the Call button.
tap_chat_header() {
    local c
    dump_ui || return 1
    c=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
best = None
for n in re.findall(r'<node[^>]*>', xml):
    if 'clickable="true"' not in n:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b:
        continue
    x1, y1, x2, y2 = (int(g) for g in b.groups())
    if y1 > 320:
        continue
    if x1 >= 140 and x2 <= 800:
        best = ((x1 + x2) // 2, (y1 + y2) // 2)
        break
if best:
    print(best[0], best[1])
PY
    ) || return 1
    [ -n "$c" ] || return 1
    adb_ shell input tap $c
}

info "Open the chat, then tap its header"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -b main -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDRESS_A" >/dev/null 2>&1

OPENED=0
for _ in $(seq 1 15); do
    if tap_chat_header >/dev/null 2>&1; then
        OPENED=1
        break
    fi
    sleep 1
done
if [ "$OPENED" = "1" ]; then
    sleep 2
else
    fail 'the chat header could not be reached, so the details page never opened'
fi

SHAPE=""
EARLY=""
for _ in $(seq 1 10); do
    SHAPE=$(adb_ logcat -d -s ContactDetails:D 2>/dev/null | tr -d '\r' \
        | grep -E "conversation=$CONVO recipients=" | tail -1)
    EARLY=$(adb_ logcat -d -s ContactDetails:D 2>/dev/null | tr -d '\r' \
        | grep -E "conversation=$CONVO recipients=[0-9]+ group=false" | head -1)
    [ -n "$SHAPE" ] && break
    sleep 1
done
if [ -z "$SHAPE" ]; then
    fail 'the details screen never reported its shape'
elif [ -n "$EARLY" ]; then
    fail "the group rendered as a 1:1 first: $(printf '%s' "$EARLY" | sed 's/^.*ContactDetails: //')"
else
    pass "the details page went straight to the group: $(printf '%s' "$SHAPE" | sed 's/^.*ContactDetails: //')"
fi

info "And the page that stays is the group's"
dump_ui >/dev/null 2>&1 || true
if grep -q "text=\"$NAME_A\"" "$TMP/ui.xml" && grep -q "text=\"$NAME_B\"" "$TMP/ui.xml"; then
    pass 'the group page lists both members'
else
    fail 'the details page did not show the group member list'
fi
BLOCK=$(res_string contact_block_report)
if [ -n "$BLOCK" ] && grep -q "text=\"$BLOCK\"" "$TMP/ui.xml"; then
    fail 'the group page kept the 1:1 Block number row'
else
    pass 'the group page has no per-person actions'
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
