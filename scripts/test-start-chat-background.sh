#!/usr/bin/env bash
# The start-chat flow opens on the conversation list's page (#604 follow-up).
#
# New conversation, New group and Name this group used to paint
# `surfaceContainer`, a step lighter than the list's `background`, so the flow
# opened on a grey slab that did not match the rest of the app. All three read
# the list's page role now. Diagnostics reports both page colours, resolved
# through the roles the screens paint with, so this is checked without a
# screenshot in every static mode and under a wallpaper palette.
#
# Fails on the old build: the start-chat line is missing and the screens paint
# the lighter surface.
#
# Run: scripts/test-start-chat-background.sh
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

PREFS="/data/data/$PKG/shared_prefs/messages_settings.xml"
SDK=$(adb_ shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
ORIG=$(adb_ shell "run-as $PKG cat $PREFS" 2>/dev/null \
    | grep -oE 'name="theme_mode">[^<]*' | cut -d'>' -f2 | tr -d '\r')
[ -z "$ORIG" ] && ORIG=system

set_theme() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
    adb_ shell am start -n "$ACT" --es set_theme "$1" >/dev/null 2>&1; sleep 7
}

back_out() {
    local n="${1:-1}" _
    for _ in $(seq "$n"); do adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 1; done
}

row_centre() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
i = xml.find(f'text="{needle}"')
if i < 0:
    raise SystemExit(0)
hits = re.findall(r'clickable="true"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml[:i])
if not hits:
    raise SystemExit(0)
x1, y1, x2, y2 = map(int, hits[-1])
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}

scroll_to_and_tap() {
    local label="$1" c
    for _ in 1 2 3 4 5 6 7 8; do
        dump_ui
        c=$(row_centre "$label")
        if [ -n "$c" ]; then
            set -- $c
            adb_ shell input tap "$1" "$2" >/dev/null 2>&1
            return 0
        fi
        adb_ shell input swipe 540 1800 540 700 300 >/dev/null 2>&1; sleep 1
    done
    return 1
}

# "<theme page>|<start-chat page>", read off the Diagnostics sheet.
read_pages() {
    adb_ shell input tap 970 143 >/dev/null 2>&1; sleep 3
    scroll_to_and_tap "Advanced settings" || { back_out 2; echo "|"; return; }
    sleep 4
    scroll_to_and_tap "Diagnostics" || { back_out 3; echo "|"; return; }
    sleep 6
    local page flow
    for _ in $(seq 1 12); do
        dump_ui
        page=$(grep -oE 'Resolved page colour: #[0-9A-F]{6}' "$TMP/ui.xml" | head -1 | sed 's/.*#//')
        flow=$(grep -oE 'Resolved start-chat page: #[0-9A-F]{6}' "$TMP/ui.xml" | head -1 | sed 's/.*#//')
        if [ -n "$page" ] && [ -n "$flow" ]; then
            back_out 3
            echo "$page|$flow"
            return 0
        fi
        adb_ shell input swipe 540 1800 540 800 300 >/dev/null 2>&1; sleep 1
    done
    back_out 3
    echo "|"
}

trap 'set_theme "$ORIG" >/dev/null 2>&1 || true' EXIT

check() {
    local mode="$1" want="$2" got page flow
    info "$mode"
    set_theme "$mode"
    got=$(read_pages)
    page=${got%%|*}
    flow=${got##*|}
    if [ -z "$page" ] || [ -z "$flow" ]; then
        bad "Diagnostics did not report both page colours in $mode"
        return
    fi
    [ "$page" = "$want" ] \
        && ok "$mode list page is #$page" \
        || bad "$mode list page is #$page, want #$want"
    [ "$flow" = "$page" ] \
        && ok "$mode start-chat page matches the list (#$flow)" \
        || bad "$mode start-chat page is #$flow but the list is #$page"
}

# Seeded page values; these must change only together with the palette.
check light "F8F9FC"
check dark "131314"
check amoled "000000"

if [ "${SDK:-0}" -ge 31 ]; then
    info "dynamic"
    set_theme dynamic
    GOT=$(read_pages)
    PAGE=${GOT%%|*}
    FLOW=${GOT##*|}
    if [ -z "$PAGE" ] || [ -z "$FLOW" ]; then
        bad "Diagnostics did not report both page colours under dynamic"
    elif [ "$FLOW" = "$PAGE" ]; then
        ok "dynamic start-chat page follows the wallpaper (#$FLOW)"
    else
        bad "dynamic start-chat page is #$FLOW but the wallpaper page is #$PAGE"
    fi
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
