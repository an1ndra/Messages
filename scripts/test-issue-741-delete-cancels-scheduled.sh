#!/usr/bin/env bash
# Issue #741: deleting a conversation must cancel/remove its scheduled messages.
#
# Seeds a conversation with a pending scheduled message, deletes the chat from
# the list (default Trash path), and asserts:
#   - the chat is trashed
#   - its scheduled_messages row is gone
#   - its AlarmManager scheduled alarm and shade countdown card are gone
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

STAMP=$(date +%s)
NUM="+1555$(printf '%07d' $((STAMP % 10000000)))"
NAME="SchedDelete $STAMP"
MARK="del741-$STAMP"
SID="issue741-$STAMP"
NOW_MS=$(( STAMP * 1000 ))
FUTURE=$(( NOW_MS + 7200000 ))
BODY="Scheduled deletion probe $STAMP"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

PREF_FILE="$TMP/prefs741.xml"
set_pref() {
    adb_ shell am force-stop "$PKG"; sleep 0.6
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" 2>/dev/null > "$PREF_FILE"
    python3 - "$PREF_FILE" "$1" "$2" <<'PY'
import re, sys
path, key, value = sys.argv[1:4]
try:
    data = open(path, encoding="utf-8").read()
except OSError:
    data = ""
if not data.strip():
    data = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
entry = f'    <boolean name="{key}" value="{value}" />'
data, hits = re.subn(rf'<boolean name="{re.escape(key)}" value="[^"]*"', entry.strip(), data)
if hits == 0:
    data = data.replace("</map>", entry + "\n</map>")
open(path, "w", encoding="utf-8").write(data)
PY
    adb_ shell "run-as $PKG sh -c 'cat > shared_prefs/messages_settings.xml'" < "$PREF_FILE" 2>/dev/null || true
}

purge() {
    sql "DELETE FROM scheduled_messages WHERE body='$BODY';" >/dev/null
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid='$SID'\"" >/dev/null 2>&1 || true
}

cleanup() {
    # force-stop cancels any alarm the fixture may have left on the old build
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
# default delete path (Trash), not permanent delete
set_pref permanent_delete_enabled false

info "Seed a conversation with a scheduled message"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:issue741 --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null
RID=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$SID'\"" | tr -d '\r' | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$NAME\" --bind data2:s:\"Sched\" --bind data3:s:\"Delete\" --bind data10:i:0" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$NUM\" --bind data2:i:2 --bind is_primary:i:1" >/dev/null

sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM','$NAME','$MARK chat',$NOW_MS,0,0,'');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$MARK chat',$NOW_MS,0,'received','sms',-1,'$NUM');" >/dev/null
sql "INSERT INTO scheduled_messages(address,body,timestamp,conversation_id,sub_id) VALUES('$NUM','$BODY',$FUTURE,$CID,-1);" >/dev/null
SCHED=$(sql "SELECT id FROM scheduled_messages WHERE body='$BODY' ORDER BY id DESC LIMIT 1;")
if [ -n "$CID" ] && [ -n "$SCHED" ]; then
    pass "seeded conversation $CID and scheduled row $SCHED"
else
    fail "seed failed (CID=$CID SCHED=$SCHED)"
    exit 1
fi

active_alarms() {
    adb_ shell "dumpsys alarm" 2>/dev/null | tr -d '\r' \
        | awk '/Pending alarms per uid:/{exit} {print}'
}

info "Launch so the alarm and countdown card are armed"
adb_ shell "am start -n $ACT" >/dev/null 2>&1
sleep 6
ALARMS=$(active_alarms | grep -c 'SCHEDULED_SEND' || true)
CARD=$(adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' | grep -cE "tag=scheduled.*id=$SCHED|id=$SCHED tag=scheduled" || true)
echo "  pre-delete: active alarm mentions=$ALARMS card matches=$CARD"

info "Delete the conversation from the list"
POS=""
for _ in $(seq 1 10); do
    dump_ui >/dev/null 2>&1 || true
    POS=$(python3 - "$TMP/ui.xml" "$BODY" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
needle = sys.argv[2]
for m in re.finditer(r'<node\b[^>]*>', xml):
    tag = m.group(0)
    if 'clickable="true"' not in tag:
        continue
    d = re.search(r'content-desc="([^"]*)"', tag)
    if not d or needle not in d.group(1):
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if b:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        raise SystemExit(0)
raise SystemExit(1)
PY
)
    [ -n "$POS" ] && break
    sleep 1
done
if [ -z "$POS" ]; then
    fail "could not find the seeded conversation row"
    grep -oE '(text|content-desc)="[^"]+"' "$TMP/ui.xml" 2>/dev/null | head -25 || true
    exit 1
fi
set -- $POS
adb_ shell input swipe "$1" "$2" "$1" "$2" 800 >/dev/null 2>&1
sleep 2
dump_ui >/dev/null 2>&1 || true
tap_text "Delete" >/dev/null 2>&1 || true
sleep 3

DEL=$(sql "SELECT deleted_at FROM conversations WHERE id=$CID;")
if [ -n "$DEL" ] && [ "$DEL" != "0" ]; then
    pass "conversation moved to Trash (deleted_at=$DEL)"
else
    fail "conversation was not trashed (deleted_at=${DEL:-missing})"
fi

LEFT=$(sql "SELECT COUNT(*) FROM scheduled_messages WHERE id=$SCHED;")
if [ "$LEFT" = "0" ]; then
    pass "scheduled message row was removed"
else
    fail "scheduled message row survived the delete"
fi

LEFT_ALARMS=$(active_alarms | grep -c 'SCHEDULED_SEND' || true)
if [ "${LEFT_ALARMS:-0}" -eq 0 ]; then
    pass "scheduled AlarmManager alarm was cancelled"
else
    fail "scheduled alarm still armed ($LEFT_ALARMS mention(s))"
    active_alarms | grep -B4 -A8 'SCHEDULED_SEND' | head -30 || true
fi

LEFT_CARD=$(adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' | grep -cE "tag=scheduled.*id=$SCHED|id=$SCHED tag=scheduled" || true)
if [ "${LEFT_CARD:-0}" -eq 0 ]; then
    pass "scheduled countdown card was cancelled"
else
    fail "scheduled countdown card survived the delete"
fi

if [ -n "$LEFT" ] && [ "$LEFT" != "0" ]; then
    # old build leaves the alarm/card; also verify a fresh launch doesn't
    # resurrect a bubble in the trashed chat
    :
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed during delete"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
