#!/usr/bin/env bash
# The folder is called "Blocked", not "Spam & Blocked".
#
# It holds blocked conversations and keyword-blocked messages; this app has no
# spam classification, and every other string on the screen already said
# "blocked". The title was borrowed from Google Messages, where the folder has a
# real Spam section. "Spam" stays the name of the inbox category a rule can file
# a thread into.
#
#   bash scripts/test-blocked-folder-label.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

cleanup() { adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true; }
trap cleanup EXIT

# The centre of the innermost clickable node that contains the given text, so a
# tap lands on the settings row rather than on the label, which on a tall screen
# can sit under the bottom inset.
tap_target_for() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
texts, clicks = [], []
for tag in re.findall(r"<node[^>]*>", xml):
    b = re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', tag)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    t = re.search(r'text="([^"]*)"', tag)
    if t and t.group(1) == want:
        texts.append((x1, y1, x2, y2))
    if 'clickable="true"' in tag:
        clicks.append((x1, y1, x2, y2))
for (x1, y1, x2, y2) in texts:
    cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
    inside = [c for c in clicks if c[0] <= cx <= c[2] and c[1] <= cy <= c[3]]
    if inside:
        inside.sort(key=lambda c: (c[2] - c[0]) * (c[3] - c[1]))
        c = inside[0]
        print(f"{(c[0] + c[2]) // 2} {(c[1] + c[3]) // 2}")
        break
PY
}

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Settings offers the folder as Blocked"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
sleep 3
FOUND=""
for _ in $(seq 1 8); do
    dump_ui || true
    FOUND=$(tap_target_for "Blocked")
    [ -n "$FOUND" ] && break
    adb_ shell input swipe 540 1700 540 900 250 >/dev/null 2>&1
    sleep 0.5
done
if [ -n "$FOUND" ]; then
    ok "the settings row is called Blocked"
else
    bad "no settings row called Blocked"
fi
if grep -q 'text="Spam &amp; Blocked"\|text="Spam & Blocked"' "$TMP/ui.xml"; then
    bad "the old Spam & Blocked label is still on the settings screen"
else
    ok "the old label is gone from settings"
fi

info "The folder screen itself is titled Blocked"
if [ -n "$FOUND" ]; then
    adb_ shell input tap $FOUND >/dev/null 2>&1
    sleep 2
fi
dump_ui || true
if grep -q 'text="Blocked"' "$TMP/ui.xml"; then
    ok "the folder opens under the title Blocked"
else
    bad "the folder did not open under the title Blocked"
fi
if grep -qiE 'text="[^"]*[Ss]pam[^"]*"' "$TMP/ui.xml"; then
    echo "    spam still on screen:"
    grep -oiE 'text="[^"]*[Ss]pam[^"]*"' "$TMP/ui.xml" | sed 's/^/    | /'
    bad "the folder still shows spam wording"
else
    ok "no spam wording is left on the folder"
fi
if grep -q 'text="No blocked conversations"' "$TMP/ui.xml"; then
    ok "the empty state says blocked, not spam"
elif grep -q 'text="No spam or blocked conversations"' "$TMP/ui.xml"; then
    bad "the empty state still says spam"
else
    ok "the folder has conversations, so no empty state is shown"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed opening the folder'
else
    ok 'no crash opening the folder'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
