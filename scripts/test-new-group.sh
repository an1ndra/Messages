#!/usr/bin/env bash
# Google Messages' New group flow: New conversation -> Create group -> type a
# name, pick two people -> Next -> the group conversation opens with both
# recipients. Mirrors the UI shipped in 2026-12.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

START=$(res_string access_start_chat)
CREATE=$(res_string contact_create_group)
TITLE=$(res_string new_group_title)
HINT=$(res_string new_group_hint)
ANYONE=$(res_string new_group_anyone_else)
NEXT=$(res_string common_next)
DONE=$(res_string common_done)
NAME=$(res_string group_name_title)
ALEX="Alex"
MOM="Mom"

app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
MAXID=$(app_sql "SELECT IFNULL(MAX(id),0) FROM conversations;")

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    app_sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE id > ${MAXID:-0}); DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE id > ${MAXID:-0}); DELETE FROM conversations WHERE id > ${MAXID:-0};" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
adb_ shell wm dismiss-keyguard >/dev/null 2>&1

# The typed query and the suggestion can carry the same text; the field is the
# top node, so pick the lowest match (the suggestion row).
tap_to_field() {
    local c x y
    c=$(center_of "To:") || return 1
    x=${c%% *}; y=${c##* }
    adb_ shell input tap $((x + 450)) "$y"
}

tap_lowest() {
    local want="$1" c
    dump_ui >/dev/null 2>&1 || return 1
    c=$(python3 - "$TMP/ui.xml" "$want" <<'PY'
import re, sys
xml = open(sys.argv[1]).read()
want = sys.argv[2]
best = None
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r' text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not t or not b or t.group(1) != want:
        continue
    y1 = int(b.group(2))
    if best is None or y1 > best[0]:
        best = (y1, (int(b.group(1)) + int(b.group(3))) // 2,
                (int(b.group(2)) + int(b.group(4))) // 2)
print(f"{best[1]} {best[2]}" if best else "")
PY
)
    [ -n "$c" ] || return 1
    adb_ shell input tap $c
}


info "New conversation offers the Google Messages controls"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
# The app can restore the last route (a chat or the group picker); walk back to
# the conversation list before looking for the FAB.
for _ in 1 2 3; do
    dump_ui >/dev/null 2>&1 || true
    if grep -qF "text=\"$START\"" "$TMP/ui.xml"; then break; fi
    adb_ shell input keyevent 4 >/dev/null 2>&1
    sleep 2
done
tap_text "$START" >/dev/null || { fail "the '$START' button is missing"; exit 1; }
sleep 3
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$CREATE\"" "$TMP/ui.xml"; then
    pass "New conversation shows '$CREATE'"
else
    fail "New conversation has no '$CREATE'"
    exit 1
fi
# The To field is the screen: no contact browser until something is typed.
if grep -qF "text=\"To:\"" "$TMP/ui.xml"; then
    pass 'the To field is on New conversation'
else
    fail 'the To field is missing'
fi

info "Create group opens the group picker"
tap_text "$CREATE" >/dev/null || { fail "'$CREATE' is not tappable"; exit 1; }
sleep 3
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$TITLE\"" "$TMP/ui.xml"; then
    pass "the picker is titled '$TITLE'"
else
    fail "the picker is not titled '$TITLE'"
fi
if grep -qF "text=\"$HINT\"" "$TMP/ui.xml"; then
    pass 'the picker shows the plural To hint'
else
    fail 'the picker hint is wrong'
fi

info "Two typed contacts can be selected"
tap_to_field >/dev/null 2>&1 || true
sleep 1
type_text "$ALEX"; sleep 2
dump_ui >/dev/null 2>&1 || true
tap_lowest "$ALEX" >/dev/null || { fail "no '$ALEX' suggestion"; exit 1; }
sleep 2
# Selecting a person moves focus to the list; the field has to be tapped again.
tap_to_field >/dev/null 2>&1 || true
sleep 2
type_text "$MOM"; sleep 2
dump_ui >/dev/null 2>&1 || true
tap_lowest "$MOM" >/dev/null || { fail "no '$MOM' suggestion"; exit 1; }
sleep 2
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$NEXT\"" "$TMP/ui.xml"; then
    pass "'$NEXT' appears with two people selected"
else
    fail "'$NEXT' did not appear"
fi

info "Next asks for the optional group name"
tap_text "$NEXT" >/dev/null || { fail "'$NEXT' is not tappable"; exit 1; }
sleep 3
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$NAME\"" "$TMP/ui.xml"; then
    pass "the naming step is titled '$NAME'"
else
    fail "the naming step did not open"
fi

info "Back from the name step returns to the picker"
# The first Back closes the keyboard, the second leaves the step.
adb_ shell input keyevent 4 >/dev/null 2>&1
sleep 2
adb_ shell input keyevent 4 >/dev/null 2>&1
sleep 3
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$ANYONE\"" "$TMP/ui.xml" && grep -qF "text=\"$NEXT\"" "$TMP/ui.xml"; then
    pass 'the picker came back with the picks kept'
else
    fail 'Back did not return to the picker with the picks'
fi
PENDING=$(app_sql "SELECT COUNT(*) FROM conversations WHERE id > ${MAXID:-0};")
[ "${PENDING:-0}" = "0" ] && pass 'no group is created before Done' \
    || fail "$PENDING group(s) were created before Done"

tap_text "$NEXT" >/dev/null || { fail "'$NEXT' is not tappable"; exit 1; }
sleep 3
tap_text "$DONE" >/dev/null || { fail "'$DONE' is not tappable"; exit 1; }
sleep 5
dump_ui >/dev/null 2>&1 || true
# The title carries bidi isolates around each name, so match the names rather
# than the rendered separator.
if ui_has "Alex" && ui_has "Mom"; then
    pass 'the group conversation opened with both names'
else
    fail 'the group conversation did not open'
fi
info "Backspace removes the last chip"
# Back out of the group that just opened; the list is underneath it.
adb_ shell input keyevent 4 >/dev/null 2>&1
sleep 3
tap_text "$START" >/dev/null || { fail "the '$START' button is missing"; exit 1; }
sleep 3
tap_text "$CREATE" >/dev/null || { fail "'$CREATE' is not tappable"; exit 1; }
sleep 3
tap_to_field >/dev/null 2>&1 || true
sleep 1
type_text "$ALEX"; sleep 2
dump_ui >/dev/null 2>&1 || true
tap_lowest "$ALEX" >/dev/null || { fail "no '$ALEX' suggestion"; exit 1; }
sleep 2
tap_to_field >/dev/null 2>&1 || true
sleep 1
type_text "$MOM"; sleep 2
dump_ui >/dev/null 2>&1 || true
tap_lowest "$MOM" >/dev/null || { fail "no '$MOM' suggestion"; exit 1; }
sleep 2
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$NEXT\"" "$TMP/ui.xml"; then
    pass "two chips show '$NEXT'"
else
    fail "'$NEXT' is missing before the backspace"
fi
adb_ shell input keyevent KEYCODE_DEL >/dev/null 2>&1
sleep 2
dump_ui >/dev/null 2>&1 || true
if grep -qF "text=\"$NEXT\"" "$TMP/ui.xml"; then
    fail 'backspace left both chips in place'
else
    pass 'backspace removed the last chip'
fi
if grep -qF "text=\"$ANYONE\"" "$TMP/ui.xml"; then
    pass 'one chip still offers Anyone else?'
else
    fail 'the remaining chip is not shown'
fi

recipients=$(app_sql "SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE id > ${MAXID:-0});")
if [ "${recipients:-0}" -eq 2 ] 2>/dev/null; then
    pass 'both people are recipients of the new conversation'
else
    fail "recipients=${recipients:-none}, expected 2"
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
