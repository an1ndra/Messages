#!/usr/bin/env bash
# Issue #709: a 1:1 contact whose saved name contains a comma was painted with
# the stacked group initials ("McDonald, Fergus" -> M + F) because the avatar
# split `name` on ", " without checking whether the conversation was a group.
#
# The avatar probe logs every drawn initial (`AvatarGlyph key=…`). A 1:1 draws
# one circle keyed on the address; the buggy group branch draws two circles
# keyed on the comma-split title.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

STAMP=$(date +%s)
ADDR="+1555$(printf '%07d' $((STAMP % 10000000)))"
NAME="McDonald, Probe${STAMP: -3}"
MARK="comma avatar probe $STAMP"
NOW=$(( $(date +%s) * 1000 ))

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR');" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$ADDR';" >/dev/null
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

info "Seed a 1:1 named '$NAME' (no group recipients)"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title)
     VALUES('$ADDR','$NAME','$MARK',$NOW,0,0,'');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$ADDR' ORDER BY id DESC LIMIT 1;")
if [ -n "$CID" ]; then
    pass "seeded 1:1 conversation (id $CID)"
else
    fail "could not seed 1:1 conversation"
    exit 1
fi
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address)
     VALUES($CID,'$MARK',$NOW,0,'received','sms',-1,'$ADDR');" >/dev/null

info "Launch the inbox and read the avatar probes"
adb_ shell logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 8
PROBES=$(adb_ shell "logcat -d -s AvatarGlyph" 2>/dev/null | tr -d '\r')

GROUP_PROBES=$(printf '%s\n' "$PROBES" | grep -F "key=$NAME" || true)
CONTACT_PROBES=$(printf '%s\n' "$PROBES" | grep -F "key=$ADDR " || true)

if [ -n "$GROUP_PROBES" ]; then
    fail "comma-name 1:1 drew the stacked group initials:"
    printf '%s\n' "$GROUP_PROBES" | sed 's/^/    /'
else
    pass "comma-name 1:1 did not draw stacked group initials"
fi

COUNT=$(printf '%s\n' "$CONTACT_PROBES" | grep -c . || true)
if [ "$COUNT" = "1" ]; then
    pass "comma-name 1:1 drew one contact avatar keyed on its address"
else
    fail "expected one contact avatar for $ADDR, got $COUNT"
fi

dump_ui >/dev/null 2>&1 || true
if grep -q "$MARK" "$TMP/ui.xml"; then
    pass "the 1:1 row is present in the inbox"
else
    fail "seeded 1:1 row was not shown"
fi

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed while drawing the comma-name contact"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
