#!/usr/bin/env bash
# Regression for #646: the composer counts SMS segments, but only on the
# provider-and-country it was asked for.
#
# The split itself is the encoding's (GSM 7-bit 160/153, mirroring the send
# path), but showing the count is scoped to the reporter's pair: PLMN 23415
# in GB (Vodafone UK; his Lebara SIM reports the same PLMN). The debug
# fake-dual-SIM flag provides both halves on this single-SIM emulator:
# T-Mobile US (310260/us, subscription 1) and Vodafone UK (23415/gb,
# subscription 7). On the US SIM a 155-character draft shows no count; after
# tapping Switch SIM onto the UK SIM the count appears as
# "<remaining> · <segments>" above the pill's top-left, past one segment it
# stays, and clearing the draft hides it again.
#
# Asserted from uiautomator dumps, so no screenshot is involved.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="segcount$(date +%s)$$"
NUM="+15550164600"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
adb_ logcat -c -b crash >/dev/null 2>&1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

pref_set() {
    adb_ shell "run-as $PKG sed -i 's/name=\"sim_subscription_id\" value=\"[^\"]*\"/name=\"sim_subscription_id\" value=\"$1\"/' shared_prefs/messages_settings.xml" >/dev/null 2>&1
}

cleanup() {
    pref_set -1
    sql "DELETE FROM messages WHERE body LIKE '%$MARK%';" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done

info "Seed a conversation to type into"
TS=$(date +%s000)
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$MARK',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -z "$CID" ] && { bad "could not seed a conversation"; exit 1; }
sql "INSERT INTO messages(conversation_id,body,timestamp,status) VALUES($CID,'$MARK seed',$TS,'received');" >/dev/null 2>&1

open_chat() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
    adb_ shell am start -n "$ACT" --ez fake_dual_sim true --es open_conversation_address "$NUM" >/dev/null 2>&1
    sleep 5
    dump_ui
}

tap_field() {
    dump_ui >/dev/null 2>&1 || true
    local field
    field=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys
try:
    xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
except OSError:
    raise SystemExit(0)
m = re.search(r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY
)
    [ -n "$field" ] || return 1
    set -- $field
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
}

type_as() {
    local n="$1" chunk
    while [ "$n" -gt 0 ]; do
        chunk=$n; [ "$chunk" -gt 50 ] && chunk=50
        adb_ shell input text "$(printf 'a%.0s' $(seq 1 "$chunk"))" >/dev/null 2>&1
        n=$((n - chunk))
        sleep 1
    done
}

clear_draft() {
    adb_ shell input keyevent 123 >/dev/null 2>&1
    for _ in $(seq 1 170); do adb_ shell input keyevent 67 >/dev/null 2>&1; done
    sleep 2
}

counter_text() {
    python3 - "$TMP/ui.decoded.xml" <<'PY'
import re, sys
try:
    s = open(sys.argv[1], encoding="utf-8", errors="replace").read()
except OSError:
    raise SystemExit(0)
m = re.search(r'text="(\d+ · \d+)"', s)
print(m.group(1) if m else "")
PY
}

wait_counter() {
    local want="$1" i got=""
    for i in $(seq 1 10); do
        dump_ui >/dev/null 2>&1 || true
        got=$(counter_text)
        [ "$got" = "$want" ] && { echo "$got"; return 0; }
        sleep 1
    done
    echo "$got"
    return 1
}

info "On the T-Mobile US SIM the count stays hidden"
pref_set 1
open_chat
tap_field || { bad "no message field found (US SIM)"; exit 1; }
type_as 155
dump_ui
if [ -z "$(counter_text)" ]; then
    ok "no segment count for 310260/us at 155/160"
else
    bad "count shown for the wrong provider/country ('$(counter_text)')"
fi
clear_draft

info "Switch onto the Vodafone UK SIM"
tap_text "Switch SIM" >/dev/null 2>&1 || bad "could not tap Switch SIM"
sleep 2
dump_ui

info "An empty draft shows no count"
if [ -z "$(counter_text)" ]; then
    ok "no segment count while the draft is empty"
else
    bad "segment count shown for an empty draft ('$(counter_text)')"
fi

info "A hundred characters in still show no count"
type_as 100
dump_ui
if [ -z "$(counter_text)" ]; then
    ok "no segment count at 100/160"
else
    bad "segment count shown early ('$(counter_text)' at 100/160)"
fi

info "Ten characters left in the first segment"
type_as 50
if GOT=$(wait_counter "10 · 1"); then
    ok "the count appears at '10 · 1'"
else
    bad "expected '10 · 1' at 150/160, saw '${GOT:-nothing}'"
fi

info "Five characters left in the first segment"
type_as 5
if GOT=$(wait_counter "5 · 1"); then
    ok "the count reads '5 · 1'"
else
    bad "expected '5 · 1', saw '${GOT:-nothing}'"
fi
if grep -cF 'content-desc="5 characters remaining, 1 messages"' "$TMP/ui.decoded.xml" >/dev/null 2>&1; then
    ok "the count carries its spoken description"
else
    bad "no spoken description for the count"
fi

info "The count sits above the pill, aligned with its left edge"
TOPLEFT=$(python3 - "$TMP/ui.decoded.xml" <<'PY'
import re, sys
try:
    s = open(sys.argv[1], encoding="utf-8", errors="replace").read()
except OSError:
    raise SystemExit(0)
def bounds(tag):
    m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    return tuple(map(int, m.groups())) if m else None
counter = field = None
for tag in re.findall(r"<node[^>]*>", s):
    if 'text="5 · 1"' in tag and counter is None:
        counter = bounds(tag)
    if 'class="android.widget.EditText"' in tag and field is None:
        field = bounds(tag)
if counter and field:
    print("ok" if counter[3] <= field[1] + 2 and counter[0] < field[0] else f"bad counter={counter} field={field}")
else:
    print(f"bad counter={counter} field={field}")
PY
)
if [ "$TOPLEFT" = "ok" ]; then
    ok "the count is above the field and aligned with the pill's left edge"
else
    bad "the count is not above the pill ($TOPLEFT)"
fi

info "Crossing into a second segment"
type_as 10
if GOT=$(wait_counter "148 · 2"); then
    ok "the count reads '148 · 2' past the split"
else
    bad "expected '148 · 2', saw '${GOT:-nothing}'"
fi

info "Clearing the draft hides the count again"
clear_draft
dump_ui
if [ -z "$(counter_text)" ]; then
    ok "no segment count once the draft is cleared"
else
    bad "segment count stayed after clearing ('$(counter_text)')"
fi

info "No crashes"
if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    bad "app crashed during the run"
else
    ok "no crashes"
fi

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
