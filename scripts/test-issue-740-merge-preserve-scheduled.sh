#!/usr/bin/env bash
# Issue #740: merging duplicate threads must relink scheduled_messages rows to
# the surviving conversation so pending bubbles stay visible/manageable.
#
# Seeds two duplicate 1:1 threads for one contact, two scheduled messages on the
# newer duplicate (plus a control scheduled row on another chat), cold-starts so
# the merge runs, and asserts the scheduled rows moved to the survivor without
# touching the control row or dropping/deleting any scheduled row.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

STAMP=$(date +%s)
N="555$(printf '%07d' $((STAMP % 10000000)))"
ADDR_A="+1$N"
ADDR_B="$N"
N3="566$(printf '%07d' $((STAMP % 10000000)))"
ADDR_C="$N3"
NAME="Sam Person"
CONTROL_NAME="Control Person"
SID="issue740-$STAMP"
MARK="sm$STAMP"
NOW_MS=$(( STAMP * 1000 ))
FUTURE=$(( NOW_MS + 7200000 ))

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM scheduled_messages WHERE body IN ('$MARK one','$MARK two','$MARK control');" >/dev/null
    sql "DELETE FROM messages WHERE body LIKE '$MARK%' OR conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B','$ADDR_C'));" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B','$ADDR_C'));" >/dev/null
    sql "DELETE FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B','$ADDR_C');" >/dev/null
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid='$SID'\"" >/dev/null 2>&1 || true
}

cleanup() {
    # force-stop first so scheduled alarms for the fixture are cancelled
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

info "Seed duplicate threads for one contact and scheduled messages on the newer duplicate"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:issue740 --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null
RID=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$SID'\"" | tr -d '\r' | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$NAME\" --bind data2:s:\"Sam\" --bind data3:s:\"Person\" --bind data10:i:0" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$ADDR_A\" --bind data2:i:2 --bind is_primary:i:1" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$ADDR_B\" --bind data2:i:2" >/dev/null

sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_A','$NAME','$MARK A',$((NOW_MS-120000)),0,0,'');" >/dev/null
CID_A=$(sql "SELECT id FROM conversations WHERE address='$ADDR_A' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_A,'$MARK A',$((NOW_MS-120000)),0,'received','sms',-1,'$ADDR_A');" >/dev/null
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_B','$NAME','$MARK B',$NOW_MS,0,0,'');" >/dev/null
CID_B=$(sql "SELECT id FROM conversations WHERE address='$ADDR_B' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_B,'$MARK B',$NOW_MS,0,'received','sms',-1,'$ADDR_B');" >/dev/null
sql "INSERT INTO scheduled_messages(address,body,timestamp,conversation_id,sub_id) VALUES('$ADDR_B','$MARK one',$FUTURE,$CID_B,-1);" >/dev/null
SID_ONE=$(sql "SELECT id FROM scheduled_messages WHERE body='$MARK one' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO scheduled_messages(address,body,timestamp,conversation_id,sub_id) VALUES('$ADDR_B','$MARK two',$((FUTURE+60000)),$CID_B,-1);" >/dev/null
SID_TWO=$(sql "SELECT id FROM scheduled_messages WHERE body='$MARK two' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$ADDR_C','$CONTROL_NAME','$MARK C',$NOW_MS,0,0,'');" >/dev/null
CID_C=$(sql "SELECT id FROM conversations WHERE address='$ADDR_C' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO scheduled_messages(address,body,timestamp,conversation_id,sub_id) VALUES('$ADDR_C','$MARK control',$FUTURE,$CID_C,-1);" >/dev/null
SID_CONTROL=$(sql "SELECT id FROM scheduled_messages WHERE body='$MARK control' ORDER BY id DESC LIMIT 1;")
if [ -n "$CID_A" ] && [ -n "$CID_B" ] && [ "$CID_A" -lt "$CID_B" ] && [ -n "$SID_ONE" ] && [ -n "$SID_TWO" ] && [ -n "$SID_CONTROL" ]; then
    pass "seeded older A ($CID_A), newer duplicate B ($CID_B), and control C ($CID_C)"
else
    fail "seed failed (A=$CID_A B=$CID_B C=$CID_C sched=$SID_ONE/$SID_TWO/$SID_CONTROL)"
    exit 1
fi

info "Cold-start the app so the duplicate merge runs"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
ROWS=0
for _ in $(seq 1 20); do
    ROWS=$(sql "SELECT COUNT(*) FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B');")
    [ "$ROWS" = "1" ] && break
    sleep 1
done
if [ "$ROWS" = "1" ]; then
    pass "duplicate threads merged into one conversation"
else
    fail "expected one merged conversation, found $ROWS"
fi

SURVIVOR=$(sql "SELECT id FROM conversations WHERE address IN ('$ADDR_A','$ADDR_B') ORDER BY id LIMIT 1;")
for pair in "$SID_ONE:$MARK one" "$SID_TWO:$MARK two"; do
    sid="${pair%%:*}"; body="${pair#*:}"
    got=$(sql "SELECT conversation_id FROM scheduled_messages WHERE id=$sid;")
    if [ "$got" = "$SURVIVOR" ]; then
        pass "scheduled '$body' moved to survivor $SURVIVOR"
    else
        fail "scheduled '$body' conversation_id=$got (expected $SURVIVOR)"
    fi
done

CTRL=$(sql "SELECT conversation_id FROM scheduled_messages WHERE id=$SID_CONTROL;")
if [ "$CTRL" = "$CID_C" ]; then
    pass "control scheduled row stayed on its own conversation $CID_C"
else
    fail "control scheduled row moved to $CTRL (expected $CID_C)"
fi

LEFT=$(sql "SELECT COUNT(*) FROM scheduled_messages WHERE id IN ($SID_ONE,$SID_TWO);")
if [ "$LEFT" = "2" ]; then
    pass "both scheduled rows still exist (not deleted)"
else
    fail "expected 2 scheduled rows after merge, found $LEFT"
fi

info "The merged chat still shows both scheduled bubbles"
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR_A" >/dev/null 2>&1
sleep 7
dump_ui >/dev/null 2>&1 || true
for body in "$MARK one" "$MARK two"; do
    if grep -qF "$body" "$TMP/ui.xml"; then
        pass "merged chat shows the scheduled bubble '$body'"
    else
        fail "merged chat is missing the scheduled bubble '$body'"
    fi
done

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed during the merge or chat open"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
