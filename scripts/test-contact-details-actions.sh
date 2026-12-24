#!/usr/bin/env bash
# The page opened by tapping a chat's header.
#
# Two things it got wrong:
#
#   * the contact action drew "Contact" until the Contacts lookup answered, then
#     turned into "Info" for anyone already saved — a promise it had to take back
#     a moment later, on every open;
#   * an alphanumeric sender's avatar took the page's *title* (the formatted
#     address) as a name, so "VK-HDFC-T" painted the initial "V" while the list
#     and the chat header painted the silhouette.
#
# What is asserted: the action label is "Info" from the first frame for a saved
# contact, and an alphanumeric sender's page shows no initial.
#
#   bash scripts/test-contact-details-actions.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

STAMP=$(date +%s)
NUM="+1555123$(printf '%04d' $((STAMP % 10000)))"
CNAME="Details Probe"
SID="probe-details-$STAMP"
ALPHA="VK-HDFC-T"
CONTACTS_DB_PATH="/data/user/0/com.android.providers.contacts/databases/contacts2.db"
CTX() { adb_su "sqlite3 $CONTACTS_DB_PATH \"$1\"" 2>/dev/null | tr -d '\r'; }

center_of() { # exact text
    dump_ui >/dev/null 2>&1
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r' text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b and t.group(1) == want:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
}

action_labels() { # what the contact-action slot reads right now
    dump_ui >/dev/null 2>&1
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for m in re.finditer(r'<node[^>]*>', xml):
    t = re.search(r' text="([^"]*)"', m.group(0))
    if t and t.group(1) in ("Contact", "Info"):
        print(t.group(1))
PY
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    CTX "DELETE FROM data WHERE raw_contact_id IN (SELECT _id FROM raw_contacts WHERE sourceid='$SID');
         DELETE FROM raw_contacts WHERE sourceid='$SID';" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://sms --where \"address='$ALPHA'\"" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://sms --where \"address='$NUM'\"" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a saved contact and a message from it"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:probe --bind account_type:s:com.local --bind sourceid:s:$SID" >/dev/null 2>&1
RID=$(CTX "SELECT _id FROM raw_contacts WHERE sourceid='$SID';")
if [ -n "$RID" ]; then
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$CNAME\"" >/dev/null 2>&1
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:\"$NUM\" --bind data2:i:2 --bind is_primary:i:1" >/dev/null 2>&1
    ok "saved contact seeded ($CNAME, $NUM)"
else
    bad "could not seed a saved contact"
fi
adb_ emu sms send "$NUM" "details probe $STAMP" >/dev/null 2>&1
sleep 4

info "Open the chat and its details page"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
dump_ui >/dev/null 2>&1
row=$(python3 - "$TMP/ui.xml" "$CNAME" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r' text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b and want in t.group(1):
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
) || true
[ -n "$row" ] && adb_ shell input tap $row && sleep 3 || { bad "no chat to open"; exit 1; }

header=$(center_of "$CNAME" || true)
[ -n "$header" ] && adb_ shell input tap $header && sleep 1 || bad "no header to tap"

info "The contact action says Info from the first frame"
SEEN=""
FIRST=""
for _ in $(seq 1 20); do
    label=$(action_labels | head -1)
    [ -n "$label" ] && SEEN="$SEEN$label "
    [ -z "$FIRST" ] && [ -n "$label" ] && FIRST="$label"
    sleep 0.1
done
case "$SEEN" in
    *Contact*)
        bad "the action promised 'Contact' before resolving to 'Info' ($SEEN)" ;;
    *Info*)
        ok "the action read 'Info' for a saved contact ($SEEN)" ;;
    *)
        bad "no contact action appeared ($SEEN)" ;;
esac
[ "$FIRST" = "Info" ] \
    && ok "the first frame already said 'Info'" \
    || bad "the first frame said '${FIRST:-nothing}'"

info "An alphanumeric sender keeps the silhouette"
adb_ shell "content insert --uri content://sms --bind address:s:$ALPHA --bind body:s:'your OTP is 1234' --bind date:l:$(date +%s)000 --bind read:i:1 --bind type:i:1 --bind seen:i:1" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
dump_ui >/dev/null 2>&1
alpha=$(python3 - "$TMP/ui.xml" "$ALPHA" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r' text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b and want in t.group(1):
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
) || true
if [ -n "$alpha" ]; then
    adb_ shell input tap $alpha; sleep 3
    head=$(center_of "$ALPHA" || true)
    [ -n "$head" ] && adb_ shell input tap $head && sleep 2
    dump_ui >/dev/null 2>&1
    if grep -q 'text="V"' "$TMP/ui.xml"; then
        bad "the page painted the initial 'V' for $ALPHA"
    else
        ok "the page shows no initial for an alphanumeric sender"
    fi
else
    bad "the alphanumeric conversation never appeared"
fi

adb_ shell am force-stop "$PKG" >/dev/null 2>&1
info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
