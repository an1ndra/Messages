#!/usr/bin/env bash
# The new-chat search: a mixed query is a name search, and the result list is
# bounded and scrollable like the group picker's.
#
# Reported: with "t1" typed, "New conversation" listed Mom, Nina, Priya, Rewards
# and Sarah above the contact it was looking for — the query's "1" was being read
# as a number filter, and most numbers contain a 1. The list was also a card that
# grew with its contents, so a long list ran past the keyboard and could not be
# scrolled.
#
#   bash scripts/test-new-chat-search.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

# The number under each visible contact row: one line per contact, and enough to
# tell two scroll positions apart.
rows() {
    grep -oE 'text="Mobile[^"]*"' "$TMP/ui.xml" | sed 's/text="//;s/"$//'
}

bottom_of_last_row() {
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
low = 0
for tag in re.findall(r"<node[^>]*>", xml):
    t = re.search(r'text="Mobile[^"]*"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b:
        low = max(low, int(b.group(4)))
print(low)
PY
}

start_chat_centre() {
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for tag in re.findall(r"<node[^>]*>", xml):
    if 'content-desc="Start chat"' not in tag:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if b:
        x1, y1, x2, y2 = map(int, b.groups())
        print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
        break
PY
}

cleanup() { adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true; }
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell pm grant "$PKG" android.permission.READ_CONTACTS >/dev/null 2>&1 || true

info "Open New conversation"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4
dump_ui || true
CENTRE=$(start_chat_centre)
if [ -n "$CENTRE" ]; then
    adb_ shell input tap $CENTRE >/dev/null 2>&1
    ok "the start-chat button opened the new conversation screen"
else
    bad "no start-chat button on the conversation list"
    echo "  PASS=$PASS FAIL=$FAIL"; exit 1
fi
sleep 2

info "A query with letters is a name search, not a number filter"
adb_ shell input text "t1" >/dev/null 2>&1
sleep 2
dump_ui || true
rows | sed 's/^/    | /'
if grep -q 'text="T1"' "$TMP/ui.xml"; then
    ok "typing t1 finds T1"
else
    bad "typing t1 does not find T1"
fi
UNRELATED=$(grep -oE 'text="(Mom|Priya Raman|Sarah Chen|Rewards Dept|Nina Okafor)"' "$TMP/ui.xml" | wc -l | tr -d ' ')
if [ "${UNRELATED:-0}" -eq 0 ]; then
    ok "no contact is listed just because its number contains a 1"
else
    bad "$UNRELATED unrelated contact(s) matched a query that starts with a letter"
fi
COUNT=$(rows | grep -c "Mobile" || true)
[ "${COUNT:-0}" -eq 1 ] && ok "exactly one contact matches t1" \
                        || bad "expected one match for t1, saw ${COUNT:-0}"

info "A digits-only query still searches numbers, in a list that scrolls"
adb_ shell input keyevent KEYCODE_MOVE_END >/dev/null 2>&1
adb_ shell input keyevent KEYCODE_DEL KEYCODE_DEL >/dev/null 2>&1
sleep 1
adb_ shell input text "1" >/dev/null 2>&1
sleep 2
dump_ui || true
BEFORE=$(rows)
BOTTOM=$(bottom_of_last_row)
if [ "${BOTTOM:-0}" -gt 0 ]; then
    ok "the number search lists contacts (last row ends at ${BOTTOM}px)"
else
    bad "typing a digit listed nothing"
fi
SCREEN=$(adb_ shell wm size | tr -d '\r' | sed -n 's/.*: [0-9]*x\([0-9]*\)/\1/p')
if [ -n "$SCREEN" ] && [ "${BOTTOM:-0}" -lt "$SCREEN" ]; then
    ok "the list stays inside the screen instead of growing past the keyboard"
else
    bad "the last row runs past the screen (bottom=${BOTTOM:-0}, screen=${SCREEN:-?})"
fi

adb_ shell input swipe 540 1200 540 700 300 >/dev/null 2>&1
sleep 1
dump_ui || true
AFTER=$(rows)
if [ "$BEFORE" != "$AFTER" ]; then
    ok "the list scrolls, so rows below the fold are reachable"
else
    bad "the list did not move: the rows under the fold are unreachable"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed while searching contacts'
else
    ok 'no crash while searching contacts'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
