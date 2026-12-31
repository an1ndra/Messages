#!/usr/bin/env bash
# Issue #739: merging duplicate threads must preserve a muted per-chat channel.
#
# Seeds two duplicate 1:1 threads for one contact, turns the newer thread's
# Notification profile on, mutes its Android channel, restarts so the merge runs,
# and asserts:
#   - the muted thread survives the merge (keeps its conversation id)
#   - its channel stays off (IMPORTANCE_NONE)
#   - a new message does not post a notification
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

STAMP=$(date +%s)
N1="555$(printf '%07d' $((STAMP % 10000000)))"
N2="555$(printf '%07d' $(( (STAMP + 1) % 10000000 )))"
ADDR_A="+1$N1"
ADDR_B_TEMP="$N2"
ADDR_B_MATCH="$N1"
NAME="Sam Person"
MARK="merge mute $STAMP"
SID="issue739-$STAMP"
NOW_MS=$(( STAMP * 1000 ))

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

channel_line() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' \
        | grep -F "NotificationChannel{mId='messages_convo_$1'" \
        | grep -v 'mDeleted=true' | head -1
}
has_channel() { [ -n "$(channel_line "$1")" ]; }
channel_importance() {
    channel_line "$1" | grep -oE 'mImportance=[0-9]+' | head -1 | cut -d= -f2
}
notif_for_id() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' \
        | grep -E "NotificationRecord.*pkg=$PKG .*id=$1 " | head -5
}

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_TEMP','$ADDR_B_MATCH'));" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_TEMP','$ADDR_B_MATCH'));" >/dev/null
    sql "DELETE FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_TEMP','$ADDR_B_MATCH');" >/dev/null
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid='$SID'\"" >/dev/null 2>&1 || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    purge
    # Relaunch once so the orphaned channel of the removed fixture is pruned.
    adb_ shell am start -n "$ACT" >/dev/null 2>&1
    sleep 4
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"; sleep 1
purge

info "Seed a contact with two address spellings and two duplicate threads"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:issue739 --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null
RID=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$SID'\"" | tr -d '\r' | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$NAME\" --bind data2:s:\"Sam\" --bind data3:s:\"Person\" --bind data10:i:0" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$ADDR_A\" --bind data2:i:2 --bind is_primary:i:1" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$ADDR_B_TEMP\" --bind data2:i:2" >/dev/null

sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_A','$NAME','$MARK A',$((NOW_MS-180000)),0,0,'');" >/dev/null
CID_A=$(sql "SELECT id FROM conversations WHERE address='$ADDR_A' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_A,'$MARK A',$((NOW_MS-180000)),0,'received','sms',-1,'$ADDR_A');" >/dev/null
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_B_TEMP','$NAME','$MARK B',$NOW_MS,0,0,'');" >/dev/null
CID_B=$(sql "SELECT id FROM conversations WHERE address='$ADDR_B_TEMP' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_B,'$MARK B',$NOW_MS,0,'received','sms',-1,'$ADDR_B_TEMP');" >/dev/null
if [ -n "$CID_A" ] && [ -n "$CID_B" ] && [ "$CID_A" -lt "$CID_B" ]; then
    pass "seeded older A ($CID_A) and newer duplicate B ($CID_B)"
else
    fail "could not seed duplicate threads (A=$CID_A B=$CID_B)"
    exit 1
fi

info "Turn B's Notification profile on and mute its Android channel"
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR_B_TEMP" >/dev/null 2>&1
sleep 6
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout "Details" >/dev/null 2>&1 || true
sleep 2
wait_layout_has "Notification profile" 8 || true
tap_switch_layout "Notification profile" >/dev/null 2>&1 || true
CH=""
for _ in $(seq 1 10); do
    if has_channel "$CID_B"; then CH="messages_convo_$CID_B"; break; fi
    sleep 1
done
if [ -n "$CH" ]; then
    pass "created B's channel ($CH)"
else
    fail "B's Notification profile did not create a channel"
    exit 1
fi

adb_ shell am start -a android.settings.CHANNEL_NOTIFICATION_SETTINGS \
    --es android.provider.extra.APP_PACKAGE "$PKG" \
    --es android.provider.extra.CHANNEL_ID "$CH" >/dev/null 2>&1
sleep 2
WM=$(adb_ shell wm size | tr -d '\r' | head -1 | grep -oE '[0-9]+x[0-9]+' | head -1)
W=${WM%x*}; H=${WM#*x}
[ -n "$W" ] && [ -n "$H" ] || { W=1080; H=2340; }
for y in $((H * 503 / 1000)) $((H * 490 / 1000)) $((H * 520 / 1000)) $((H * 480 / 1000)); do
    adb_ shell input tap $((W * 866 / 1000)) "$y" >/dev/null 2>&1
    sleep 1
    [ "$(channel_importance "$CID_B")" = "0" ] && break
done
if [ "$(channel_importance "$CID_B")" = "0" ]; then
    pass "B's channel is muted (importance=0)"
else
    fail "could not mute B's channel (importance=$(channel_importance "$CID_B"))"
    adb_ shell input keyevent 4 >/dev/null 2>&1
    exit 1
fi
adb_ shell input keyevent 4 >/dev/null 2>&1 || true

info "Make B the same number as A and cold-start so the merge runs"
sql "UPDATE conversations SET address='$ADDR_B_MATCH' WHERE address='$ADDR_B_TEMP';" >/dev/null
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1

ROWS=0
for _ in $(seq 1 20); do
    ROWS=$(sql "SELECT COUNT(*) FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_MATCH');")
    [ "$ROWS" = "1" ] && break
    sleep 1
done
if [ "$ROWS" = "1" ]; then
    pass "duplicate threads merged into one conversation"
else
    fail "expected one merged conversation, found $ROWS"
fi

SURVIVOR=$(sql "SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_MATCH') ORDER BY id LIMIT 1;")
if [ "$SURVIVOR" = "$CID_B" ]; then
    pass "muted newer thread B ($CID_B) survived the merge"
else
    fail "survivor was $SURVIVOR, expected muted thread $CID_B"
fi

if has_channel "$CID_B"; then
    imp=$(channel_importance "$CID_B")
    if [ "$imp" = "0" ]; then
        pass "B's channel survived muted (importance=0)"
    else
        fail "B's channel survived but is unmuted (importance=$imp)"
    fi
else
    fail "B's muted channel was deleted by the merge"
fi

info "A new message stays quiet on the merged, muted conversation"
sleep 3
adb_ shell input keyevent 3 >/dev/null 2>&1 || true
sleep 1
adb_ emu sms send "$ADDR_A" "$MARK after merge" >/dev/null 2>&1 || true
GOT_MSG=0
for _ in $(seq 1 15); do
    GOT_MSG=$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id=$SURVIVOR AND body='$MARK after merge';")
    [ "$GOT_MSG" = "1" ] && break
    sleep 1
done
if [ "$GOT_MSG" = "1" ]; then
    pass "the incoming message reached the merged conversation"
else
    fail "the incoming message did not reach the merged conversation"
fi
sleep 2
if notif_for_id "$SURVIVOR" | grep -q "NotificationRecord"; then
    fail "merged chat posted a notification despite the mute"
else
    pass "no notification posted for the muted merged chat"
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed during the merge"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
