#!/usr/bin/env bash
# Issue #737: merging duplicate threads must keep the combined unread count.
#
# Seeds a read thread (+1 spelling) and a newer duplicate national-spelling
# thread with 3 unread messages, cold-starts the app so mergeSplitConversations
# runs, and asserts the surviving thread keeps unread_count=3, keeps all 4
# messages, and still shows the unread badge in the inbox.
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
MARK="merge unread $STAMP"
SID="issue737-$STAMP"
NOW_MS=$(( STAMP * 1000 ))

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_TEMP','$ADDR_B_MATCH'));" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_TEMP','$ADDR_B_MATCH'));" >/dev/null
    sql "DELETE FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_TEMP','$ADDR_B_MATCH');" >/dev/null
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid='$SID'\"" >/dev/null 2>&1 || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    purge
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

info "Seed one saved contact with both address spellings"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:issue737 --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null
RID=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$SID'\"" | tr -d '\r' | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
if [ -n "$RID" ]; then
    pass "seeded saved contact (raw id $RID)"
else
    fail "could not seed saved contact"
    exit 1
fi
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$NAME\" --bind data2:s:\"Sam\" --bind data3:s:\"Person\" --bind data10:i:0" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$ADDR_A\" --bind data2:i:2 --bind is_primary:i:1" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$ADDR_B_TEMP\" --bind data2:i:2" >/dev/null

info "Seed read thread A ($ADDR_A) and duplicate thread B ($ADDR_B_TEMP) with 3 unread"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_A','$NAME','Thread A $MARK - already read',$((NOW_MS-180000)),0,0,'');" >/dev/null
CID_A=$(sql "SELECT id FROM conversations WHERE address='$ADDR_A' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_A,'Thread A $MARK - already read',$((NOW_MS-180000)),0,'received','sms',-1,'$ADDR_A');" >/dev/null
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_B_TEMP','$NAME','Thread B $MARK - 3 unread',$((NOW_MS-60000)),3,0,'');" >/dev/null
CID_B=$(sql "SELECT id FROM conversations WHERE address='$ADDR_B_TEMP' ORDER BY id DESC LIMIT 1;")
for i in 1 2 3; do
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_B,'Thread B $MARK - unread $i',$((NOW_MS-180000 + i*60000)),0,'received','sms',-1,'$ADDR_B_TEMP');" >/dev/null
done
if [ -n "$CID_A" ] && [ -n "$CID_B" ]; then
    pass "seeded two duplicate threads with unread counts 0 and 3"
else
    fail "could not seed duplicate threads"
    exit 1
fi

# Make B the national spelling of A and cold-start so the merge pass folds them.
info "Make B the same person as A and cold-start the app"
sql "UPDATE conversations SET address='$ADDR_B_MATCH' WHERE address='$ADDR_B_TEMP';" >/dev/null
adb_ shell "am force-stop $PKG"; sleep 1
adb_ shell "am start -n $ACT" >/dev/null 2>&1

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

UNREAD=$(sql "SELECT unread_count FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_MATCH') ORDER BY id LIMIT 1;")
if [ "$UNREAD" = "3" ]; then
    pass "merged thread kept the combined unread_count=3"
else
    fail "merged unread_count=$UNREAD (expected 3)"
fi

MSGS=$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B_MATCH'));")
if [ "$MSGS" = "4" ]; then
    pass "all four messages survived the merge"
else
    fail "expected 4 messages after merge, found $MSGS"
fi

info "Check the inbox row still shows the unread badge"
sleep 2
dump_ui >/dev/null 2>&1 || true
ROW=$(grep -oE 'content-desc="[^"]*"' "$TMP/ui.xml" 2>/dev/null | grep -F "$MARK" | head -1 || true)
if printf '%s' "$ROW" | grep -q '3 unread"$'; then
    pass "inbox row still announces the 3 unread badge"
else
    fail "inbox row lost its unread badge: ${ROW:-missing}"
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed while merging duplicate threads"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
