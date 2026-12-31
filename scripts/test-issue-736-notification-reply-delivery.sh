#!/usr/bin/env bash
# Issue #736: replying from a notification must request a delivery report when
# the Delivery reports setting is enabled, so the reply reaches "Delivered"
# just like a message sent from the chat screen.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

STAMP=$(date +%s)
NUM="+1555736$(printf '%04d' $((STAMP % 10000)))"
INCOMING="ping from notification test $STAMP"
REPLY="reply from notification test $STAMP"
SID="issue736-$STAMP"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

prefs_file() {
    local tmp="$TMP/issue736-settings.xml"
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" > "$tmp" 2>/dev/null
    if [ ! -s "$tmp" ]; then
        printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > "$tmp"
    fi
    printf '%s' "$tmp"
}

rewrite_delivery_pref() {
    local want="$1" tmp
    tmp=$(prefs_file)
    python3 - "$tmp" "$want" <<'PY'
import re, sys
path, want = sys.argv[1], sys.argv[2]
s = open(path, encoding="utf-8").read()
s = re.sub(r'\n?\s*<boolean name="delivery_reports_enabled" value="[^"]*"\s*/>', '', s)
if want != "unset":
    s = s.replace("</map>", "    <boolean name=\"delivery_reports_enabled\" value=\"%s\" />\n</map>" % want)
open(path, "w", encoding="utf-8").write(s)
PY
    adb_ shell "run-as $PKG sh -c 'mkdir -p shared_prefs'"
    adb_ shell "run-as $PKG sh -c 'cat > shared_prefs/messages_settings.xml'" < "$tmp"
}

stored_delivery() {
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" 2>/dev/null \
        | grep -o 'name="delivery_reports_enabled" value="[a-z]*"' \
        | grep -o '[a-z]*"$' | tr -d '"'
}

purge() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');\"" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');\"" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM participants WHERE normalized_destination='$NUM';\"" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM conversations WHERE address='$NUM';\"" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid='$SID'\"" >/dev/null 2>&1 || true
}

ORIG_DELIVERY=""
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sleep 1
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    purge
    sleep 1
    purge
    if [ -n "${ORIG_DELIVERY:-}" ]; then
        rewrite_delivery_pref "$ORIG_DELIVERY" >/dev/null 2>&1 || true
    else
        rewrite_delivery_pref unset >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

# A reply tap in the shade needs the app process alive to post/own the notification.
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 3
ORIG_DELIVERY=$(stored_delivery)
adb_ shell pm grant "$PKG" android.permission.RECEIVE_SMS >/dev/null 2>&1 || true
adb_ shell pm grant "$PKG" android.permission.READ_SMS >/dev/null 2>&1 || true
adb_ shell pm grant "$PKG" android.permission.SEND_SMS >/dev/null 2>&1 || true
adb_ shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed an incoming message and enable Delivery reports"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 1
purge
rewrite_delivery_pref true
if [ "$(stored_delivery)" = "true" ]; then
    pass "delivery_reports_enabled is true"
else
    fail "could not enable delivery_reports_enabled (now '$(stored_delivery)')"
fi
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 3
adb_ shell input keyevent KEYCODE_HOME
adb_ emu sms send "$NUM" "$INCOMING" >/dev/null 2>&1
sleep 4

info "Reply through the notification action"
adb_ shell cmd statusbar expand-notifications >/dev/null 2>&1
sleep 2
TAPPED=0
for _ in $(seq 1 8); do
    if dump_ui; then
        COORD=$(python3 - "$TMP/ui.xml" "$NUM" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, num = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(1)
num_y = None
reply = None
def bounds(n):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
    return tuple(map(int, m.groups())) if m else None
for n in root.iter("node"):
    txt = (n.get("text") or "") + " " + (n.get("content-desc") or "")
    if num in txt:
        b = bounds(n)
        if b:
            num_y = b[1]
            break
if num_y is None:
    sys.exit(1)
for n in root.iter("node"):
    txt = (n.get("text") or "").strip().lower()
    desc = (n.get("content-desc") or "").strip().lower()
    if txt == "reply" or desc == "reply":
        b = bounds(n)
        if b and b[1] > num_y and (reply is None or b[1] < reply[0]):
            reply = ((b[1] + b[3]) // 2, (b[0] + b[2]) // 2)
if reply is None:
    sys.exit(1)
print(reply[1], reply[0])
PY
)
        if [ -n "$COORD" ]; then
            adb_ shell input tap $COORD
            TAPPED=1
            break
        fi
    fi
    sleep 1
done
if [ "$TAPPED" = "1" ]; then
    pass "tapped Reply on the incoming-message notification"
else
    fail "could not find the Reply action for $NUM"
fi

sleep 2
if dump_ui; then
    EDIT_COORD=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for n in root.iter("node"):
    if (n.get("class") or "").endswith("EditText"):
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
        if m:
            b = tuple(map(int, m.groups()))
            print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
            break
PY
)
    SEND_COORD=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for n in root.iter("node"):
    if (n.get("content-desc") or "").lower() == "send":
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
        if m:
            b = tuple(map(int, m.groups()))
            print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
            break
PY
)
else
    EDIT_COORD=""; SEND_COORD=""
fi
if [ -n "$EDIT_COORD" ] && [ -n "$SEND_COORD" ]; then
    adb_ shell input tap $EDIT_COORD
    sleep 1
    type_text "$REPLY"
    sleep 1
    adb_ shell input tap $SEND_COORD
    pass "typed and sent the notification reply"
else
    fail "notification reply input/send controls not found (edit='$EDIT_COORD' send='$SEND_COORD')"
fi

sleep 4
adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true

info "The notification reply receives its delivery report"
STATUS=""; DELIVERED_AT=""
for _ in $(seq 1 10); do
    ROW=$(sql "SELECT status || '|' || delivered_at FROM messages WHERE body='$REPLY' ORDER BY id DESC LIMIT 1;")
    STATUS=${ROW%%|*}
    DELIVERED_AT=${ROW##*|}
    if [ "$STATUS" = "delivered" ]; then break; fi
    sleep 1
done
if [ "$STATUS" = "delivered" ]; then
    pass "notification reply is marked delivered (status=$STATUS)"
else
    fail "notification reply stayed '${STATUS:-missing}' (expected delivered)"
fi
if [ -n "$DELIVERED_AT" ] && [ "$DELIVERED_AT" != "0" ]; then
    pass "delivery timestamp was stored"
else
    fail "delivery timestamp was not stored (delivered_at=${DELIVERED_AT:-?})"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -c "$PKG" >/dev/null 2>&1; then
    fail "app crashed during notification reply"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
