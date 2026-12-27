#!/usr/bin/env bash
# Regression for #707: a thread the user is viewing at the very bottom must
# stay pinned to the bottom when the keyboard opens.
#
# The keyboard shrinks the list viewport without moving its scroll offset, so
# the newest message and its timestamp used to slip under the composer. The
# worst case was after scrolling up and then returning to the bottom (by the
# jump button or by hand): the old follow effect disabled itself on the first
# drag and never re-armed.
#
# The keyboard is driven through the debug-only `ime_probe_inset_px` extra so
# the same inset path runs on apksim (which has no IME) and on an emulator.
# The probe is raised and lowered through `am start` on the singleTop activity.
#
#   bash scripts/test-issue-707-keyboard-bottom.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

STAMP=$(date +%s)
NUM="+1555707$(printf '%04d' $((STAMP % 10000)))"
MARK="kbpin$STAMP$$"
TAIL="newest marker $MARK"
ROWS=46
TS=$(( STAMP * 1000 ))
SIZE=$(adb_ shell wm size 2>/dev/null | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1)
SCREEN_W=${SIZE%x*}
SCREEN_H=${SIZE#*x}
KB_INSET=$(( SCREEN_H * 38 / 100 ))
SWIPE_X=$(( SCREEN_W / 2 ))
SWIPE_FROM_Y=$(( SCREEN_H * 40 / 100 ))
SWIPE_TO_Y=$(( SCREEN_H * 85 / 100 ))

HOST_DB=""
if [ "$(adb_ shell getprop ro.product.model 2>/dev/null | tr -d '\r')" = "droidsim" ]; then
    # apksim's adbd has no run-as; its sandbox stores the app's database on the host.
    APKSIM_DIR="$(apksim path "${APKSIM_INSTANCE:-com.anindra.messages}" 2>/dev/null || true)"
    HOST_DB="$APKSIM_DIR/data/data/$PKG/databases/messages.db"
fi

sql() {
    if [ -n "$HOST_DB" ]; then
        python3 - "$HOST_DB" "$1" <<'PY'
import sqlite3, sys
con = sqlite3.connect(sys.argv[1])
cur = con.cursor()
cur.execute(sys.argv[2])
if cur.description:
    for row in cur.fetchall():
        print("\t".join("" if v is None else str(v) for v in row))
con.commit()
con.close()
PY
    else
        printf '%s' "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db" 2>/dev/null | tr -d '\r'
    fi
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null
    sql "DELETE FROM participants WHERE normalized_destination='$NUM';" >/dev/null
}
trap cleanup EXIT

bounds_contains() {
    dump_ui >/dev/null 2>&1 || return 1
    python3 - "$TMP/ui.decoded.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r' text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if t and b and want in t.group(1):
        print(*b.groups()); sys.exit(0)
sys.exit(1)
PY
}

edit_bounds() {
    dump_ui >/dev/null 2>&1 || return 1
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    if 'class="android.widget.EditText"' in tag:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if b:
            print(*b.groups()); sys.exit(0)
sys.exit(1)
PY
}

wait_for() { # wait_for <marker> <tries>
    local i
    for i in $(seq 1 "${2:-15}"); do
        bounds_contains "$1" >/dev/null 2>&1 && return 0
        sleep 1
    done
    return 1
}

keyboard() { # keyboard <inset px>  (0 closes it)
    adb_ shell am start -n "$ACT" --ei ime_probe_inset_px "$1" >/dev/null 2>&1
}

tail_above_composer() {
    local tail comp ty2 cy1
    tail=$(bounds_contains "$TAIL" 2>/dev/null) || return 2
    comp=$(edit_bounds 2>/dev/null) || return 3
    ty2=$(awk '{print $4}' <<< "$tail")
    cy1=$(awk '{print $2}' <<< "$comp")
    echo "tail bottom=$ty2 composer top=$cy1" >&2
    [ "$ty2" -le "$cy1" ]
}

info "0. seed a long conversation"
adb_ shell pm clear "$PKG" >/dev/null 2>&1
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 4
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1

sql "INSERT INTO conversations(address,name,snippet,timestamp,last_is_me) VALUES('$NUM','$MARK','$TAIL',$TS,0);" >/dev/null
CONV=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
if [ -z "$CONV" ]; then
    bad "could not seed the conversation"
    printf '\n[RESULT] %d passed, %d failed\n' "$PASS" "$FAIL"
    exit 1
fi
for i in $(seq 1 $((ROWS - 1))); do
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) VALUES($CONV,'filler $MARK $i',$((TS + i * 60000)),1,'sent','text');" >/dev/null
done
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) VALUES($CONV,'$TAIL',$((TS + ROWS * 60000)),1,'sent','text');" >/dev/null
COUNT=$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id=$CONV;")
[ "${COUNT:-0}" -eq "$ROWS" ] \
    && ok "seeded $COUNT messages" \
    || bad "expected $ROWS messages, found ${COUNT:-0}"

info "1. open the chat at the bottom and wait for the old follow window to expire"
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
if wait_for "$TAIL" 15; then
    ok "chat opened on the newest message"
else
    bad "chat did not open on the newest message"
    exit 1
fi
sleep 11

BEFORE_COMP=$(edit_bounds 2>/dev/null || true)
keyboard "$KB_INSET"
sleep 2
AFTER_COMP=$(edit_bounds 2>/dev/null || true)
if [ -n "$BEFORE_COMP" ] && [ -n "$AFTER_COMP" ]; then
    by=$(awk '{print $2}' <<< "$BEFORE_COMP")
    ay=$(awk '{print $2}' <<< "$AFTER_COMP")
    if [ $((by - ay)) -gt $((KB_INSET / 2)) ]; then
        ok "keyboard inset raised the composer (${by}px -> ${ay}px)"
    else
        bad "keyboard inset did not raise the composer (${by}px -> ${ay}px)"
    fi
else
    bad "could not measure the composer before and after the keyboard"
fi
if tail_above_composer; then
    ok "newest message stayed visible above the composer when the keyboard opened"
else
    bad "newest message slipped under the composer when the keyboard opened (rc=$?)"
fi

info "2. scroll up, return to the bottom with the jump button, then open the keyboard"
keyboard 0
sleep 2
adb_ shell input swipe "$SWIPE_X" "$SWIPE_FROM_Y" "$SWIPE_X" "$SWIPE_TO_Y" 400 >/dev/null 2>&1
sleep 1
adb_ shell input swipe "$SWIPE_X" "$SWIPE_FROM_Y" "$SWIPE_X" "$SWIPE_TO_Y" 400 >/dev/null 2>&1
sleep 2
if bounds_contains "$TAIL" >/dev/null 2>&1; then
    bad "scrolling up did not leave the bottom"
else
    ok "scrolled away from the bottom"
fi
JUMP="$(res_string chat_scroll_to_latest)"
if tap_text "$JUMP" >/dev/null 2>&1; then
    sleep 3
    if bounds_contains "$TAIL" >/dev/null 2>&1; then
        ok "jump-to-latest button returned to the newest message"
    else
        bad "jump-to-latest button did not reach the newest message"
    fi
else
    bad "jump-to-latest button was not found"
fi
keyboard "$KB_INSET"
sleep 2
if tail_above_composer; then
    ok "newest message stayed above the composer after a manual return to the bottom"
else
    bad "newest message slipped under the composer after a manual return to the bottom (rc=$?)"
fi

info "3. scrolled up into history, the keyboard must not snap the thread down"
keyboard 0
sleep 2
adb_ shell input swipe "$SWIPE_X" "$SWIPE_FROM_Y" "$SWIPE_X" "$SWIPE_TO_Y" 400 >/dev/null 2>&1
sleep 1
adb_ shell input swipe "$SWIPE_X" "$SWIPE_FROM_Y" "$SWIPE_X" "$SWIPE_TO_Y" 400 >/dev/null 2>&1
sleep 2
keyboard "$KB_INSET"
sleep 2
if bounds_contains "$TAIL" >/dev/null 2>&1; then
    bad "opening the keyboard snapped a thread that was being read in history"
else
    ok "a thread scrolled into history kept its place when the keyboard opened"
fi

info "4. keyboard minimise must not add a settle bounce"
CHAT_SCREEN="$(dirname "$0")/../app/src/main/java/com/anindra/messages/ui/ChatScreen.kt"
if grep -q "keyboardSettle" "$CHAT_SCREEN"; then
    bad "chat list still translates the thread on a keyboard toggle"
else
    ok "chat list stays put on keyboard minimise (no settle translation)"
fi

printf '\n[RESULT] %d passed, %d failed\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
