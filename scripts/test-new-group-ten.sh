#!/usr/bin/env bash
# Regression: create a group with TEN people through the picker and land in a
# thread whose recipient list holds all ten. Exercises chip wrapping, the Next
# pill with a full To field, the naming step and the create-on-Done path.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

START=$(res_string access_start_chat)
CREATE=$(res_string contact_create_group)
NEXT=$(res_string common_next)
DONE=$(res_string common_done)
NAME=$(res_string group_name_title)

PICKS=(Alex Bank Carlos Dad Emma Jake Mom Nina Priya Sarah)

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
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 6

info "Open the group picker"
tap_text "$START" >/dev/null || { fail "the '$START' button is missing"; exit 1; }
sleep 4
tap_text "$CREATE" >/dev/null || { fail "'$CREATE' is not tappable"; exit 1; }
sleep 4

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
    if not t or not b:
        continue
    if not (t.group(1) == want or t.group(1).startswith(want + " ")):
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

tap_to_field() {
    local c x y
    c=$(center_of "To:") || return 1
    x=${c%% *}; y=${c##* }
    adb_ shell input tap $((x + 450)) "$y"
}

info "Pick ten people"
for i in "${!PICKS[@]}"; do
    who=${PICKS[$i]}
    # The picker keeps the caret in the To field after a pick, so only the
    # first name needs the field tapped; tapping again can land on a chip.
    if [ "$i" -eq 0 ]; then tap_to_field >/dev/null 2>&1 || true; sleep 1; fi
    type_text "$who"; sleep 3
    dump_ui >/dev/null 2>&1 || true
    tap_lowest "$who" >/dev/null || { fail "no suggestion for '$who'"; exit 1; }
    sleep 3
done

dump_ui >/dev/null 2>&1 || true
CHIPS=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1]).read()
picks = "Alex Bank Carlos Dad Emma Jake Mom Nina Priya Sarah".split()
texts = re.findall(r' text="([^"]*)"', xml)
n = sum(1 for want in picks if any(t == want or t.startswith(want + " ") for t in texts))
print(n)
PY
)
[ "$CHIPS" = "10" ] && pass 'all ten chips are in the To field' \
    || fail "only $CHIPS of 10 chips are in the To field"

if grep -qF "text=\"$NEXT\"" "$TMP/ui.xml"; then
    pass "'$NEXT' is available with ten people"
else
    fail "'$NEXT' did not appear"
fi

info "Name it and finish"
tap_text "$NEXT" >/dev/null || { fail "'$NEXT' is not tappable"; exit 1; }
sleep 3
dump_ui >/dev/null 2>&1 || true
grep -qF "text=\"$NAME\"" "$TMP/ui.xml" && pass "the naming step opened" \
    || fail 'the naming step did not open'
tap_text "$DONE" >/dev/null || { fail "'$DONE' is not tappable"; exit 1; }
sleep 6

CID=$(app_sql "SELECT id FROM conversations WHERE id > ${MAXID:-0} ORDER BY id DESC LIMIT 1;")
[ -n "$CID" ] && pass "the group thread was created (id $CID)" \
    || { fail 'no conversation was created'; exit 1; }

RECIPS=$(app_sql "SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=$CID;")
[ "$RECIPS" = "10" ] && pass 'the thread has all ten recipients' \
    || fail "expected 10 recipients, found $RECIPS"

TITLE=$(app_sql "SELECT group_title FROM conversations WHERE id=$CID;")
COUNT=0
for who in "${PICKS[@]}"; do
    case "$TITLE" in *"$who"*) COUNT=$((COUNT + 1));; esac
done
[ "$COUNT" = "10" ] && pass 'the generated title names all ten' \
    || fail "the title names $COUNT of 10 ('$TITLE')"

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
