#!/usr/bin/env bash
# Tapping a message reveals its time and SIM. The reveal used to grow the row,
# which the chat's follow-the-bottom effect read as "the newest row left the
# screen" and answered by snapping the list to the end: a jump through rows that
# had not been laid out yet, which reads as the screen going blank for a moment.
#
# What is asserted is the jump, not the pixels: the message that was tapped has
# to stay where it was, and a time has to appear. On the old build the tap moves
# the list to the bottom, so the same text node lands far away or disappears.
#
#   bash scripts/test-chat-reveal-no-jump.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

y_of() { # y of the first text node containing $1
    dump_ui >/dev/null 2>&1
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r' text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b and want in t.group(1):
        print((int(b.group(2)) + int(b.group(4))) // 2); sys.exit(0)
sys.exit(1)
PY
}

tap_text() {
    dump_ui >/dev/null 2>&1
    xy=$(python3 - "$TMP/ui.xml" "$1" <<'PY'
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
) || return 1
    adb_ shell input tap ${xy% *} ${xy#* }
}

info "Seed a conversation long enough to scroll"
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
STAMP=$(date +%s)
for i in $(seq 1 12); do
    adb_ emu sms send +15551234567 "reveal probe $STAMP message $i" >/dev/null 2>&1
    sleep 0.2
done
sleep 4

info "Open it and scroll up so the list is not parked at the bottom"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
# The app can come back on the screen it was left on; walk back to the list.
for _ in 1 2 3; do
    dump_ui >/dev/null 2>&1
    grep -q 'text="Pinned conversations"' "$TMP/ui.xml" 2>/dev/null || break
    adb_ shell input keyevent KEYCODE_BACK >/dev/null 2>&1; sleep 1
done
dump_ui >/dev/null 2>&1
row=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if b and 'clickable="true"' in tag:
        x1, y1, x2, y2 = map(int, b.groups())
        if y2 - y1 > 100 and x2 - x1 > 700 and y1 > 300:
            print((x1 + x2) // 2, (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
) || true
[ -n "$row" ] && adb_ shell input tap $row && sleep 3 || { bad "no conversation to open"; exit 1; }
adb_ shell input swipe 540 900 540 1800 300 >/dev/null 2>&1
sleep 1

TARGET="reveal probe $STAMP message 3"
BEFORE=$(y_of "$TARGET" || true)
if [ -n "$BEFORE" ]; then
    ok "the message to tap is on screen (y=$BEFORE)"
else
    bad "the seeded message is not on screen; cannot measure the jump"
fi

info "Tap it: the time must appear without the list moving"
tap_text "$TARGET" >/dev/null 2>&1 || true
sleep 2
AFTER=$(y_of "$TARGET" || true)
if [ -n "$BEFORE" ] && [ -n "$AFTER" ]; then
    DELTA=$(( AFTER > BEFORE ? AFTER - BEFORE : BEFORE - AFTER ))
    if [ "$DELTA" -le 40 ]; then
        ok "the tapped message stayed in place (moved ${DELTA}px)"
    else
        bad "the list jumped when the time was revealed (moved ${DELTA}px)"
    fi
else
    bad "the tapped message is no longer on screen after the tap"
fi

dump_ui >/dev/null 2>&1
if grep -qE 'text="[0-9]{1,2}:[0-9]{2}' "$TMP/ui.xml"; then
    ok "a time is showing after the tap"
else
    bad "no time appeared for the tapped message"
fi

adb_ shell am force-stop "$PKG" >/dev/null 2>&1
info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
