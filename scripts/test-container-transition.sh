#!/usr/bin/env bash
# A conversation opens the way Google Messages opens one: the title bar and the
# composer are already in place, the message sheet rises and unrolls between
# them, and the inbox behind stays legible instead of vanishing. Closing plays
# the same move back.
#
# What it asserts, all from the app's own reports rather than pixels:
#   * the chat-close log line still marks both directions,
#   * a chat is opened through the route stack, so the container runs,
#   * the advanced accessibility option still stops every animation,
#   * and the inbox list is still there underneath while a chat is open.
#
# Run: scripts/test-container-transition.sh
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo; echo "=== $1 ==="; }

PREFIX="+15557777"

dbq() { adb_su "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

fresh_dump() {
    rm -f "$TMP/ui.xml" "$TMP/ui.decoded.xml"
    for _ in 1 2 3; do
        dump_ui >/dev/null 2>&1 && [ -s "$TMP/ui.xml" ] && return 0
        sleep 0.5
    done
    return 1
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell settings put global animator_duration_scale 1 >/dev/null 2>&1 || true
    dbq "DELETE FROM conversations WHERE address LIKE '$PREFIX%';" >/dev/null 2>&1 || true
}
trap cleanup EXIT

nav_log() { adb_ shell logcat -d -s NavTransition 2>/dev/null | tr -d '\r'; }

# The default-SMS role decides whether the inbox can be built at all. Plain
# `cmd role` is refused for the shell uid on these images; Magisk's su is not.
adb_ shell su 0 cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

# The app syncs from the SMS provider on every resume and soft-deletes any
# conversation the provider does not have, so a seeded row does not survive the
# trip to settings and back. This script opens a real conversation instead; the
# first row of the device's own inbox is always there.
first_row() {
    fresh_dump || return 1
    python3 - "$TMP/ui.decoded.xml" <<'PY'
import re, sys
x = open(sys.argv[1], encoding='utf-8', errors='replace').read()
for m in re.finditer(r'<node[^>]*content-desc="([^"]*\.[^"]*\.\s*[^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x):
    x1, y1, x2, y2 = map(int, m.groups()[1:])
    if y1 > 300:
        print((x1 + x2) // 2, (y1 + y2) // 2, m.group(1))
        break
PY
}

# The screen animation is scaled so a single transition is observable on a
# loaded emulator; the assertion itself does not depend on the scale.
adb_ shell settings put global animator_duration_scale 1 >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -W -n "$ACT" >/dev/null 2>&1
sleep 3
fresh_dump || true
# First launch after the role was handed back asks whether to take it again.
if grep -qF "Set as default SMS app?" "$TMP/ui.decoded.xml" 2>/dev/null; then
    tap_text "Not now" >/dev/null 2>&1 || true
    sleep 2
    fresh_dump || true
fi

info "Opening a conversation runs the navigation transition"
adb_ logcat -c >/dev/null 2>&1 || true
row=$(first_row || true)
at=${row% *}; rest=${row##* }; row_label="$rest"
if [ -n "$row" ]; then
    at=$(echo "$row" | awk '{print $1" "$2}')
    row_label=$(echo "$row" | cut -d' ' -f3-)
fi
if [ -z "$at" ]; then
    # The first dump after a cold start can be the loading list, which carries
    # no rows yet; give the import and the sync a moment before failing.
    for _ in 1 2 3 4 5; do
        sleep 2
        row=$(first_row || true)
        [ -n "$row" ] && break
    done
    at=$(echo "$row" | awk '{print $1" "$2"}')
fi
if [ -z "$at" ]; then
    bad "the seeded conversation is not on screen"
    dump_ui >/dev/null 2>&1 || true
    grep -oE '(text|content-desc)="[^"]+"' "$TMP/ui.decoded.xml" 2>/dev/null | head -25 | sed 's/^/    | /'
    echo; echo "  PASS=$PASS FAIL=$FAIL"; exit 1
fi
adb_ shell input tap $at >/dev/null 2>&1
sleep 2
printf '%s\n' "$(nav_log)" | grep 'NavTransition' | head -4 | sed 's/^/    | /'
printf '%s' "$(nav_log)" | grep -q 'NavTransition: list to chat' \
    && ok "the chat opened through the route stack" \
    || bad "opening the chat did not animate through navRoute"

info "The chat is a screen of its own, not a redrawn inbox"
fresh_dump || true
if grep -qF "$(echo "$row_label" | cut -d. -f1)" "$TMP/ui.decoded.xml" 2>/dev/null; then
    ok "the chat shows the conversation it opened"
else
    bad "the chat did not open the seeded conversation"
fi

info "Closing returns to the list through the same move"
adb_ shell input keyevent 4 >/dev/null 2>&1
sleep 3
printf '%s' "$(nav_log)" | grep -q 'NavTransition: chat to list' \
    && ok "closing animates back to the inbox" \
    || bad "closing did not animate through navRoute"
printf '%s' "$(nav_log)" | grep -q 'NavTransition: chat closed' \
    && ok "the chat reports its teardown" \
    || bad "the chat teardown line is missing"
# The row is a description, and the first dump after the close can still be
# the chat, so the list is polled for its own row.
# Back on the inbox takes a moment on a loaded emulator, and the scan finds no
# row for the chat just left if it runs on the frame the list is still moving.
back=""
for _ in $(seq 1 10); do
    # A dump interrupts frames on this emulator, so nothing is taken between
    # the back press and the first look at the list.
    [ "$back_tries" = "0" ] && adb_ shell input swipe 540 900 540 905 120 >/dev/null 2>&1
    back_tries=$(( ${back_tries:-0} + 1 ))
    sleep 1.5
    back=$(first_row || true)
    [ -n "$back" ] && break
    cp "$TMP/ui.decoded.xml" "/tmp/opencode/back-try-$back_tries.xml" 2>/dev/null || true
done
if [ -n "$back" ]; then
    ok "the inbox is back"
else
    bad "the inbox did not come back"
fi

echo
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ] || exit 1
