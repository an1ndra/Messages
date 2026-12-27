#!/usr/bin/env bash
# Issue #712: deleting the newest message from its notification must clear the
# unread it contributed and move the conversation back to the older message.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

STAMP=$(date +%s)
NUM="+1555712$(printf '%04d' $((STAMP % 10000)))"
NAME="Sam Person"
OLD="older read message $STAMP"
NEW="new unread message $STAMP"
NOW_MS=$(( STAMP * 1000 ))
OLD_MS=$(( NOW_MS - 300000 ))
SID="issue712-$STAMP"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid='$SID'\"" >/dev/null 2>&1 || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    purge
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"; sleep 1
purge

info "Seed a read conversation with a new unread message"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:issue712 --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null
RID=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$SID'\"" | tr -d '\r' | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$NAME\" --bind data2:s:\"Sam\" --bind data3:s:\"Person\" --bind data10:i:0" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$NUM\" --bind data2:i:2 --bind is_primary:i:1" >/dev/null

sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM','$NAME','$OLD',$OLD_MS,0,0,'');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$OLD',$OLD_MS,0,'received','sms',-1,'$NUM');" >/dev/null
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$NEW',$NOW_MS,0,'received','sms',-1,'$NUM');" >/dev/null
sql "UPDATE conversations SET snippet='$NEW',timestamp=$NOW_MS,unread_count=1 WHERE id=$CID;" >/dev/null
NEWID=$(sql "SELECT id FROM messages WHERE body='$NEW' AND conversation_id=$CID;")
OLDID=$(sql "SELECT id FROM messages WHERE body='$OLD' AND conversation_id=$CID;")
if [ -n "$CID" ] && [ -n "$NEWID" ] && [ -n "$OLDID" ]; then
    pass "seeded conversation $CID with old and new messages"
else
    fail "seed failed (CID=$CID NEW=$NEWID OLD=$OLDID)"
    exit 1
fi

info "Delete the newest message through DeleteMessageReceiver"
adb_ shell "am start -n $ACT" >/dev/null 2>&1
sleep 4
adb_ shell "su 0 sh -c 'am broadcast -n $PKG/.sms.DeleteMessageReceiver -a com.anindra.messages.NOTIFICATION_DELETE --es address $NUM --ei notif_id $CID --el conversation_id $CID'" >/dev/null 2>&1 || true
DELETED=0
for _ in $(seq 1 10); do
    D=$(sql "SELECT deleted_at FROM messages WHERE id=$NEWID;")
    if [ -n "$D" ] && [ "$D" != "0" ]; then DELETED=1; break; fi
    sleep 1
done
if [ "$DELETED" = "1" ]; then
    pass "new message moved to Trash"
else
    fail "new message was not deleted from the notification receiver"
fi

UNREAD=$(sql "SELECT unread_count FROM conversations WHERE id=$CID;")
if [ "$UNREAD" = "0" ]; then
    pass "conversation unread badge cleared"
else
    fail "conversation stayed unread (unread_count=${UNREAD:-?})"
fi

TS=$(sql "SELECT timestamp FROM conversations WHERE id=$CID;")
SNIP=$(sql "SELECT snippet FROM conversations WHERE id=$CID;")
if [ "$TS" = "$OLD_MS" ] && [ "$SNIP" = "$OLD" ]; then
    pass "conversation preview fell back to the older message"
else
    fail "preview wrong (timestamp=$TS expected=$OLD_MS snippet=$SNIP)"
fi

OLD_DEL=$(sql "SELECT deleted_at FROM messages WHERE id=$OLDID;")
if [ "$OLD_DEL" = "0" ]; then
    pass "older message left untouched"
else
    fail "older message changed (deleted_at=$OLD_DEL)"
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed during delete"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
