#!/usr/bin/env bash
# Two options the redesigned settings tree lost, back on Inbox settings: Drafts
# and the SIM indicator.
#
# Both settings were still read at runtime — drafts by the conversation list, the
# SIM indicator by the chat rows — but nothing in the new UI could change them,
# so anyone who had turned either off could never turn it back on. The switches
# now write them, and the list and the widget honour the drafts one.
#
#   bash scripts/test-inbox-settings-options.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

PREFS="shared_prefs/messages_settings.xml"

pref() {
    adb_ shell "run-as '$PKG' cat $PREFS 2>/dev/null" | tr -d '\r' \
        | sed -n "s/.*name=\"$1\" value=\"\([a-z]*\)\".*/\1/p" | head -1
}

# The switch that belongs to a labelled row: the checkable node sharing its
# vertical centre. Resolution-independent, unlike a fixed x.
switch_for() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
labels, checks = [], []
for tag in re.findall(r"<node[^>]*>", xml):
    b = re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', tag)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    t = re.search(r'text="([^"]*)"', tag)
    if t and t.group(1) == want:
        labels.append((y1, y2))
    if 'checkable="true"' in tag:
        checks.append((x1, y1, x2, y2))
for (ly1, ly2) in labels:
    ly = (ly1 + ly2) // 2
    # Nearest centre, not containment: a row with a subtitle puts the label's
    # centre ~80px above the switch, so containment matches nothing.
    near = sorted(checks, key=lambda c: abs(((c[1] + c[3]) // 2) - ly))
    if near and abs(((near[0][1] + near[0][3]) // 2) - ly) <= 220:
        c = near[0]
        print(f"{(c[0] + c[2]) // 2} {(c[1] + c[3]) // 2}")
        raise SystemExit
PY
}

centre_of_text() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for tag in re.findall(r"<node[^>]*>", xml):
    t = re.search(r'text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b and t.group(1) == want:
        x1, y1, x2, y2 = map(int, b.groups())
        print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
        break
PY
}

# The inbox card is longer than the screen, so a row has to be scrolled to
# before it can be read or tapped.
reveal() {
    for _ in $(seq 1 8); do
        dump_ui || true
        grep -q "text=\"$1\"" "$TMP/ui.xml" && return 0
        adb_ shell input swipe 540 1700 540 900 250 >/dev/null 2>&1
        sleep 0.5
    done
    return 1
}

cleanup() { adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true; }
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Open Inbox settings"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
sleep 3
dump_ui || true
INBOX=$(centre_of_text "Inbox settings")
if [ -n "$INBOX" ]; then
    adb_ shell input tap $INBOX >/dev/null 2>&1
    sleep 2
    ok "the inbox settings screen opened"
else
    bad "no Inbox settings row"
    echo "  PASS=$PASS FAIL=$FAIL"; exit 1
fi
info "Both switches are on the inbox screen"
for label in "Drafts" "SIM indicator"; do
    if reveal "$label"; then
        ok "the $label row is there"
    else
        bad "the $label row is missing"
    fi
done

info "The Drafts switch writes the setting the list reads"
reveal "Drafts" || true
BEFORE=$(pref drafts_enabled)
TARGET=$(switch_for "Drafts")
if [ -n "$TARGET" ]; then
    adb_ shell input tap $TARGET >/dev/null 2>&1
    sleep 1
    AFTER=$(pref drafts_enabled)
    if [ -n "$AFTER" ] && [ "$AFTER" != "$BEFORE" ]; then
        ok "Drafts toggled ${BEFORE:-unset} -> $AFTER"
    else
        bad "the Drafts switch did not change the stored value (${BEFORE:-unset} -> ${AFTER:-unset})"
    fi
    # Back to the default (on) whether the key existed before this run or not,
    # so the AVD is not left with drafts or the SIM label switched off.
    if [ "$AFTER" = "false" ]; then
        adb_ shell input tap $TARGET >/dev/null 2>&1
        sleep 1
    fi
else
    bad "no switch found beside the Drafts row"
fi

info "The SIM indicator switch writes its setting"
reveal "SIM indicator" || true
BEFORE=$(pref show_sim_indicator)
TARGET=$(switch_for "SIM indicator")
if [ -n "$TARGET" ]; then
    adb_ shell input tap $TARGET >/dev/null 2>&1
    sleep 1
    AFTER=$(pref show_sim_indicator)
    if [ -n "$AFTER" ] && [ "$AFTER" != "$BEFORE" ]; then
        ok "SIM indicator toggled ${BEFORE:-unset} -> $AFTER"
    else
        bad "the SIM indicator switch did not change the stored value (${BEFORE:-unset} -> ${AFTER:-unset})"
    fi
    if [ "$AFTER" = "false" ]; then
        adb_ shell input tap $TARGET >/dev/null 2>&1
        sleep 1
    fi
else
    bad "no switch found beside the SIM indicator row"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed toggling the inbox options'
else
    ok 'no crash toggling the inbox options'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
