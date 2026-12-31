#!/usr/bin/env bash
# Regression: the conversation-details screen shows the saved contact NAME and
# the phone NUMBER beneath it. Previously a saved contact showed only the name
# (the number was never rendered).
#
# Seeds its own contact + conversation so it does not depend on demo data.
# Run: scripts/test-contact-details.sh
set -euo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }

NAME="Sarah"
NUM="+15551230010"
SID="contactdetails$(date +%s)"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" >/dev/null 2>&1 && return 0
    adb_ shell "su -c \"sqlite3 /data/data/$PKG/databases/messages.db \\\"$1\\\"\"" >/dev/null 2>&1 || true
}

delete_thread() {
    db_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM'); DELETE FROM conversations WHERE address='$NUM'; DELETE FROM participants WHERE normalized_destination='$NUM';"
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    delete_thread
}
trap cleanup EXIT

seed_contact() {
    adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:demo --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null 2>&1
    local rid
    rid=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$SID'\"" 2>/dev/null | grep -oE '_id=[0-9]+' | head -1 | cut -d= -f2 | tr -d '\r')
    [ -z "$rid" ] && return 1
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:l:$rid --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:$NAME" >/dev/null 2>&1
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:l:$rid --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$NUM --bind data2:l:0" >/dev/null 2>&1
}

info "seeding saved contact $NAME / $NUM"
seed_contact || fail 'could not seed the saved contact'
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
bash ./grant-permissions.sh >/dev/null 2>&1 || true

info "seeding an incoming SMS from $NUM"
delete_thread
adb_ shell am start -n "$ACT" >/dev/null; sleep 3
adb_ emu sms send "$NUM" "details probe $(date +%s)" >/dev/null
sleep 3
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null; sleep 4

dump_ui >/dev/null 2>&1
if grep -qE 'text="[^"]*Sarah[^"]*"' "$TMP/ui.xml"; then
    pass 'chat header shows the saved contact name'
else
    fail 'chat header does not show the saved contact name'
fi

info "opening conversation details"
c=$(center_of_contains "More options") || c=""
[ -n "$c" ] && adb_ shell input tap $c; sleep 1
c=$(center_of "Details") || c=""
[ -n "$c" ] && adb_ shell input tap $c; sleep 2
dump_ui >/dev/null 2>&1

if grep -q 'text="Notification profile"' "$TMP/ui.xml"; then
    pass 'reached the conversation-details screen'
else
    fail 'could not open the conversation-details screen'
fi
if grep -qE 'text="[^"]*Sarah[^"]*"' "$TMP/ui.xml"; then
    pass 'details screen shows the saved contact name'
else
    fail 'details screen is missing the saved contact name'
fi
if grep -qE 'text="[^"]*0010[^"]*"' "$TMP/ui.xml"; then
    pass 'details screen shows the phone number beneath the name'
else
    fail 'details screen hides the phone number for a saved contact'
fi

# The participant card lists the person even for a 1:1 (like Google Messages),
# so the saved contact name appears in the header and again in the member row.
if grep -qE 'text="(1 other person|[0-9]+ other people)"' "$TMP/ui.xml"; then
    pass 'participant count row still shown'
else
    fail 'participant count row disappeared'
fi
if grep -q 'text="Add people"' "$TMP/ui.xml"; then
    pass 'Add people affordance still shown'
else
    fail 'Add people affordance disappeared'
fi
NAME_ROWS=$(grep -oE 'text="[^"]*Sarah[^"]*"' "$TMP/ui.xml" | wc -l | tr -d ' ')
if [ "${NAME_ROWS:-0}" -ge 2 ]; then
    pass 'participant card lists the person for a 1:1'
else
    fail 'participant card does not list the person for a 1:1'
fi

# $NAME is seeded into Contacts, so the second action button must offer to open
# the existing person ("Info"), not to create them a second time ("Add").
if grep -q 'text="Info"' "$TMP/ui.xml"; then
    pass 'saved contact offers Info instead of Add'
else
    fail 'saved contact still offers Add / create-new-contact'
fi

# Add people must open the in-app picker. It used to launch the system
# "create new contact" activity instead, which is a different thing entirely.
c=$(center_of "Add people") || c=""
[ -n "$c" ] && adb_ shell input tap $c; sleep 2
dump_ui >/dev/null 2>&1
if grep -q 'text="Create group"' "$TMP/ui.xml"; then
    pass 'Add people opens the in-app picker'
else
    fail 'Add people did not open the in-app picker'
fi

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
