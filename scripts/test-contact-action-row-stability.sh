#!/usr/bin/env bash
# Regression: the Call and Contact icons must not move when a label appears
# or changes.
#
# The two actions sit in one centred row. Each button used to be as wide as its
# content, so when the wider "Contact" label showed up (or "Contact" replaced
# the shorter "Info" for a saved contact) the pair was re-centred and both
# icons slid sideways.
#
# Seeds its own unsaved number so the wide "Contact" label is the one on
# screen, opens the details page and reads the icon bounds from a uiautomator
# dump: the two icons must be symmetric about the screen centre, and their
# clickable slots equally wide. No screenshots.
#
# Run: scripts/test-contact-action-row-stability.sh
set -euo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }

NUM="+15550123456"
CALL_LABEL=$(res_string action_call)
CONTACT_LABEL=$(res_string action_contact)
INFO_LABEL=$(res_string action_info)

# At the default font scale the English "Contact" label happens to fit inside
# the 48dp icon, so the old content-sized row was symmetric and the bug was
# invisible. A large font scale is exactly the state where it bites (and a
# setting real users run): the label grows, the icon does not.
FONT_SCALE=$(adb_ shell settings get system font_scale | tr -d '\r')
restore_font() {
    if [ -z "$FONT_SCALE" ] || [ "$FONT_SCALE" = "null" ]; then
        adb_ shell settings delete system font_scale >/dev/null 2>&1 || true
    else
        adb_ shell settings put system font_scale "$FONT_SCALE" >/dev/null 2>&1 || true
    fi
}

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" >/dev/null 2>&1 && return 0
    adb_ shell "su -c \"sqlite3 /data/data/$PKG/databases/messages.db \\\"$1\\\"\"" >/dev/null 2>&1 || true
}

delete_thread() {
    db_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM'); DELETE FROM conversations WHERE address='$NUM'; DELETE FROM participants WHERE normalized_destination='$NUM';"
}

# The probe number must not be in Contacts, or the details page offers the
# short "Info" label and the wide-label layout is never exercised.
scrub_contact() {
    local rids rid
    rids=$(adb_ shell "content query --uri content://com.android.contacts/data --projection raw_contact_id --where \"data1='$NUM'\"" 2>/dev/null \
        | grep -oE 'raw_contact_id=[0-9]+' | cut -d= -f2 | tr -d '\r' | sort -u || true)
    for rid in $rids; do
        adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"_id=$rid\"" >/dev/null 2>&1 || true
    done
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    delete_thread
    scrub_contact
    restore_font
}
trap cleanup EXIT

info "preparing $NUM as an unsaved contact"
adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb_ shell settings put system font_scale 1.5 >/dev/null 2>&1 || true
scrub_contact
delete_thread
bash ./grant-permissions.sh >/dev/null 2>&1 || true
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null
if ! wait_for_text "More options" 20; then
    fail "the chat for $NUM never opened"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit 1
fi

info "opening conversation details"
tap_text "More options" >/dev/null || true
if wait_for_text "Details" 10; then
    tap_text "Details" >/dev/null || true
else
    fail "the overflow menu never listed Details"
fi
if ! wait_for_text "Notification profile" 15; then
    fail "the details page never opened"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit 1
fi
pass "reached the conversation-details page"

# Read the icon nodes by their content description, walk up to the clickable
# slot each one sits in, and report both geometries.
geoms=$(python3 - "$TMP/ui.xml" "$CALL_LABEL" "$CONTACT_LABEL" "$INFO_LABEL" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, call, contact, info = sys.argv[1:5]
root = ET.parse(path).getroot()
parent = {c: p for p in root.iter() for c in p}

def bounds(node):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    return tuple(map(int, m.groups())) if m else None

def find(label):
    for n in root.iter("node"):
        if n.get("content-desc") == label and not n.get("text"):
            p = parent.get(n)
            while p is not None and p.get("clickable") != "true":
                p = parent.get(p)
            if p is not None:
                return n
    return None

def slot(node):
    p = parent.get(node)
    while p is not None and p.get("clickable") != "true":
        p = parent.get(p)
    return p

screen = bounds(next(root.iter("node")))
first = find(call)
second = find(contact)
second_label = contact
if second is None:
    second = find(info)
    second_label = info
if first is None or second is None:
    print("found=no")
    sys.exit(0)
b1, b2 = bounds(first), bounds(second)
s1, s2 = bounds(slot(first)), bounds(slot(second))
print("found=yes")
print("second_label=%s" % second_label)
print("screen_width=%d" % screen[2])
print("first_center=%d" % ((b1[0] + b1[2]) // 2))
print("second_center=%d" % ((b2[0] + b2[2]) // 2))
print("first_slot=%d" % (s1[2] - s1[0]))
print("second_slot=%d" % (s2[2] - s2[0]))
PY
)

field() { printf '%s\n' "$geoms" | sed -n "s/^$1=//p"; }
if [ "$(field found)" != "yes" ]; then
    fail "the Call/Contact action icons are not on the details page"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit 1
fi

second_label=$(field second_label)
screen_width=$(field screen_width)
first_center=$(field first_center)
second_center=$(field second_center)
first_slot=$(field first_slot)
second_slot=$(field second_slot)

if [ "$second_label" = "$CONTACT_LABEL" ]; then
    pass "the wide '$CONTACT_LABEL' label is the one on screen"
else
    fail "expected the '$CONTACT_LABEL' label, got '$second_label' (probe number is saved?)"
fi

mid=$(( (first_center + second_center) / 2 ))
offset=$(( mid - screen_width / 2 ))
[ "$offset" -lt 0 ] && offset=$(( -offset ))
if [ "$offset" -le 4 ]; then
    pass "the two icons are symmetric about the screen centre (off by ${offset}px)"
else
    fail "the icon pair is off-centre by ${offset}px: a wider label moved the icons"
fi

slot_delta=$(( first_slot - second_slot ))
[ "$slot_delta" -lt 0 ] && slot_delta=$(( -slot_delta ))
if [ "$slot_delta" -le 2 ]; then
    pass "both action slots are equally wide (${first_slot}px / ${second_slot}px)"
else
    fail "the action slots differ in width (${first_slot}px / ${second_slot}px): the label sizes its button"
fi

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
