#!/usr/bin/env bash
# Regression for #672: a keyword-blocked message can be read, restored even
# while the keyword still matches, and its sender can be allowed past the
# keyword filter.
#
# Seeds a long blocked message plus the "free prize" keyword directly in the
# app's database, drives Settings → Blocked → Messages on the emulator, and
# asserts the row opens a reading preview with Restore / Allow sender, that
# Restore returns the row to the chat, and that Allow sender both restores the
# row and stores the sender in the keyword allowlist.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }

MARK="spam672_$(date +%s)_$$"
ADDR="+15551230000"
BODY="You won a free prize. The hidden tail only the preview shows: $MARK"
PREF="/data/data/$PKG/shared_prefs/messages_settings.xml"
OWNER=$(adb_ shell stat -c '%u:%g' "$PREF" 2>/dev/null | tr -d '\r')
ORIG_PREF="$TMP/spam672-settings.xml"
adb_ shell "cat '$PREF'" > "$ORIG_PREF" 2>/dev/null || true

db() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
seed_locked() {
    local body="$1" ts
    ts=$(adb_ shell date +%s%3N | tr -d '\r')
    db "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR');
        DELETE FROM conversations WHERE address='$ADDR';
        INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,archived,blocked,deleted_at)
            VALUES('$ADDR','Sam','$body',$ts,0,0,0,0,0);
        INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,deleted_at,blocked_reason,address)
            VALUES((SELECT id FROM conversations WHERE address='$ADDR'),'$body',$ts,0,'received','sms',$ts,'blocked_keyword','$ADDR');" >/dev/null
}
write_prefs() {
    adb_ shell "cat '$PREF'" > "$TMP/spam672-current.xml" 2>/dev/null || true
    python3 - "$TMP/spam672-current.xml" "$ADDR" <<'PY'
import sys, xml.etree.ElementTree as ET
path, addr = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(path).getroot()
except Exception:
    root = ET.Element("map")
for old in list(root.findall("set")):
    name = old.get("name")
    if name == "blocked_keywords":
        for s in list(old): old.remove(s)
        e = ET.SubElement(old, "string"); e.text = "free prize"
    if name == "keyword_allowed_senders":
        root.remove(old)
if root.find("./set[@name='blocked_keywords']") is None:
    s = ET.SubElement(root, "set", {"name": "blocked_keywords"})
    e = ET.SubElement(s, "string"); e.text = "free prize"
ET.ElementTree(root).write(path, encoding="utf-8", xml_declaration=True)
PY
    adb_ shell "cat > '$PREF'" < "$TMP/spam672-current.xml"
    adb_ shell "chown ${OWNER:-u0_a133:u0_a133} '$PREF'; chmod 660 '$PREF'"
}
allowed_has_addr() {
    adb_ shell "cat '$PREF'" 2>/dev/null | grep -qF "$ADDR"
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR');
        DELETE FROM conversations WHERE address='$ADDR';
        DELETE FROM participants WHERE normalized_destination='$ADDR';" >/dev/null 2>&1 || true
    if [[ -s "$ORIG_PREF" ]]; then
        adb_ shell "cat > '$PREF'" < "$ORIG_PREF" 2>/dev/null || true
        adb_ shell "chown ${OWNER:-u0_a133:u0_a133} '$PREF'; chmod 660 '$PREF'" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

open_blocked_messages() {
    adb_ shell am force-stop "$PKG" >/dev/null
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null
    sleep 4
    if dump_ui && grep -Fq 'Set as default SMS app?' "$TMP/ui.xml"; then tap_text 'Not now'; sleep 2; fi
    for _ in 1 2 3 4 5; do
        tap_text 'Blocked' >/dev/null 2>&1 && break
        sleep 1
    done
    sleep 2
    tap_text 'Messages' >/dev/null 2>&1
    sleep 2
}

adb_ shell am force-stop "$PKG" >/dev/null
write_prefs
seed_locked "$BODY"

open_blocked_messages
if wait_for_text 'Sam' 5; then pass 'blocked message is listed'; else fail 'blocked message is listed'; fi
tap_text 'Sam' >/dev/null 2>&1
sleep 2
if wait_for_text 'Allow sender' 4; then
    pass 'tapping the blocked message opens the reading preview'
    if ui_has "hidden tail only the preview shows: $MARK"; then
        pass 'preview shows the full message body'
    else
        fail 'preview shows the full message body'
    fi
else
    fail 'tapping the blocked message opens the reading preview'
    fail 'preview shows the full message body'
fi
if tap_text 'Restore' >/dev/null 2>&1; then
    sleep 2
    if [[ "$(db "SELECT COUNT(*) FROM messages WHERE body='$BODY' AND deleted_at=0 AND blocked_reason='';")" == 1 ]]; then
        pass 'Restore puts the message back while the keyword still matches'
    else
        fail 'Restore puts the message back while the keyword still matches'
    fi
else
    fail 'Restore is available in the preview'
fi

seed_locked "$BODY"
open_blocked_messages
tap_text 'Sam' >/dev/null 2>&1
sleep 2
if tap_text 'Allow sender' >/dev/null 2>&1; then
    sleep 2
    if [[ "$(db "SELECT COUNT(*) FROM messages WHERE body='$BODY' AND deleted_at=0 AND blocked_reason='';")" == 1 ]]; then
        pass 'Allow sender restores the message to its conversation'
    else
        fail 'Allow sender restores the message to its conversation'
    fi
    if allowed_has_addr; then
        pass 'Allow sender stores the sender in the keyword allowlist'
    else
        fail 'Allow sender stores the sender in the keyword allowlist'
    fi
else
    fail 'Allow sender is available in the preview'
fi

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
