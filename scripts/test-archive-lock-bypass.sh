#!/usr/bin/env bash
# Regression: Archive Lock must not be bypassed by
#   1. turning the screen off while the Archived list is open,
#   2. multi-selecting / bulk-deleting a sealed archived row in the inbox,
#   3. the home search's Starred scope exposing a message from a sealed chat.
#
# Run with Archive Lock on and "Show archived chats in main list" on. The
# script enables both through the real settings page (so the PIN prompt is
# exercised), then logs out to a cold process for each path.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

PREFS="shared_prefs/messages_settings.xml"
TEST_PIN=1234
MARK="ArcBypass$(date +%s)$$"
SUFFIX=$(printf '%04d' $((RANDOM % 10000)))
ARCH_ADDR="+15551$SUFFIX"
NORMAL_ADDR="+15552$SUFFIX"
ARCH_BODY="archived secret $MARK"
STAR_BODY="starred secret $MARK"
NORMAL_BODY="normal hello $MARK"
TS=$(( $(date +%s) * 1000 ))

had_credential=0
[ "$(adb_ shell locksettings get-disabled 2>/dev/null | tr -d '\r')" = "false" ] && had_credential=1

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
pref_bool() { # key default
    local line
    line=$(adb_ shell "run-as $PKG cat $PREFS 2>/dev/null" | tr -d '\r' \
        | grep -oE "name=\"$1\" value=\"[a-z]+\"" \
        | sed -E 's/.*value="([a-z]+)".*/\1/' | head -1)
    if [ -n "$line" ]; then
        echo "$line"
    else
        echo "$2"
    fi
}
wait_pref() { # key want
    local i
    for i in $(seq 1 20); do
        [ "$(pref_bool "$1" "")" = "$2" ] && return 0
        sleep 0.5
    done
    return 1
}
set_pref_raw() { # key value
    adb_ shell "run-as $PKG cat $PREFS" > "$TMP/prefs.xml" 2>/dev/null || return 0
    python3 - "$TMP/prefs.xml" "$1" "$2" <<'PY'
import re, sys
path, key, val = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path, encoding='utf-8').read()
pat = re.compile(r'<boolean name="%s" value="[a-z]+" />' % re.escape(key))
first = True
def repl(_):
    global first
    if first:
        first = False
        return '<boolean name="%s" value="%s" />' % (key, val)
    return ''
if pat.search(s):
    s = pat.sub(repl, s)
else:
    s = s.replace('</map>', '    <boolean name="%s" value="%s" />\n</map>' % (key, val), 1)
open(path, 'w', encoding='utf-8').write(s)
PY
    adb_ shell "run-as $PKG sh -c 'cat > $PREFS'" < "$TMP/prefs.xml" >/dev/null 2>&1 || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$ARCH_ADDR','$NORMAL_ADDR'));" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address IN ('$ARCH_ADDR','$NORMAL_ADDR');" >/dev/null 2>&1
    sql "DELETE FROM participants WHERE normalized_destination IN ('$ARCH_ADDR','$NORMAL_ADDR');" >/dev/null 2>&1
    # Restore only the two settings this test turns on, as they were found.
    set_pref_raw show_archived_in_main "$prior_show_in_main"
    set_pref_raw archive_lock_enabled "$prior_archive_lock"
    if [ "$had_credential" = 0 ]; then
        adb_ shell locksettings clear --old "$TEST_PIN" >/dev/null 2>&1
    fi
    adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    adb_ shell wm dismiss-keyguard >/dev/null 2>&1
}
trap cleanup EXIT

capture() { # name
    [ -n "${EVIDENCE_PREFIX:-}" ] && shot "${EVIDENCE_PREFIX}-$1" >/dev/null 2>&1 || true
}

wake_device() {
    adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    adb_ shell wm dismiss-keyguard >/dev/null 2>&1
}
prompt_is_up() {
    local i
    for i in $(seq 1 8); do
        adb_ shell dumpsys window 2>/dev/null | grep -q "BiometricPrompt" && return 0
        sleep 1
    done
    return 1
}
prompt_still_up() { adb_ shell dumpsys window 2>/dev/null | grep -q "BiometricPrompt"; }
enter_pin() {
    local attempt
    for attempt in 1 2 3; do
        prompt_still_up || return 0
        sleep 2
        adb_ shell input text "$TEST_PIN" >/dev/null 2>&1; sleep 1
        adb_ shell input keyevent 66 >/dev/null 2>&1; sleep 3
        prompt_still_up || return 0
        sleep 1
    done
}
row_centre() { # exact text label; centre of enclosing clickable
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
i = xml.find('text="%s"' % needle)
if i < 0: raise SystemExit(0)
hits = re.findall(r'clickable="true"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml[:i])
if not hits: raise SystemExit(0)
x1, y1, x2, y2 = map(int, hits[-1])
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}
desc_centre() { # content-desc exact
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
m = re.search(r'content-desc="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(needle), xml)
if not m: raise SystemExit(0)
x1, y1, x2, y2 = map(int, m.groups())
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}
text_centre() { # exact text node
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
for tag in re.findall(r'<node[^>]*>', xml):
    m = re.search(r'text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if m and b and m.group(1) == needle:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        raise SystemExit(0)
PY
}
# Nearest checkable control sharing a labelled row's vertical band.
switch_for() { # label
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8', errors='replace').read()
want = sys.argv[2]
labels, checks = [], []
for tag in re.findall(r'<node[^>]*>', xml):
    b = re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', tag)
    if not b: continue
    x1, y1, x2, y2 = map(int, b.groups())
    t = re.search(r'text="([^"]*)"', tag)
    if t and t.group(1) == want:
        labels.append((y1, y2))
    if 'checkable="true"' in tag:
        checks.append((x1, y1, x2, y2))
for (ly1, ly2) in labels:
    ly = (ly1 + ly2) // 2
    near = sorted(checks, key=lambda c: abs(((c[1] + c[3]) // 2) - ly))
    if near and abs(((near[0][1] + near[0][3]) // 2) - ly) <= 220:
        c = near[0]
        print(f"{(c[0] + c[2]) // 2} {(c[1] + c[3]) // 2}")
        raise SystemExit
PY
}
scroll_to_label() {
    local label="$1" i
    for i in $(seq 1 8); do
        dump_ui || true
        grep -qF "text=\"$label\"" "$TMP/ui.xml" 2>/dev/null && return 0
        adb_ shell input swipe 540 1800 540 700 300 >/dev/null 2>&1; sleep 1
    done
    return 1
}
tap_label() {
    local c
    scroll_to_label "$1" || return 1
    c=$(row_centre "$1")
    [ -z "$c" ] && return 1
    set -- $c
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
}
open_archiving_page() {
    wake_device
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1; sleep 6
    tap_label "Inbox settings" || return 1
    tap_label "Archiving" || return 1
}
tap_switch() { # label
    scroll_to_label "$1" || return 1
    local c
    c=$(switch_for "$1")
    [ -z "$c" ] && return 1
    set -- $c
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
}
open_inbox() {
    wake_device
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
    adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 6
    wait_for_text "Start chat" 12 >/dev/null 2>&1 || true
}
tap_archived_button() {
    dump_ui || return 1
    local c
    c=$(desc_centre "Archived")
    [ -z "$c" ] && return 1
    set -- $c
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
}
ui_has_text() { dump_ui >/dev/null 2>&1 && grep -qF "text=\"$1\"" "$TMP/ui.xml"; }
ui_has_contains() { dump_ui >/dev/null 2>&1 && grep -qF "$1" "$TMP/ui.xml"; }
wait_text() { # exact text; tries
    local i tries="${2:-10}"
    for i in $(seq 1 "$tries"); do
        ui_has_text "$1" && return 0
        sleep 1
    done
    return 1
}
wait_contains() { # substring in text or content-desc; tries
    local i tries="${2:-10}"
    for i in $(seq 1 "$tries"); do
        ui_has_contains "$1" && return 0
        sleep 1
    done
    return 1
}
unlock_phone() {
    adb_ shell input keyevent KEYCODE_SLEEP >/dev/null 2>&1; sleep 2
    adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1; sleep 1
    adb_ shell wm dismiss-keyguard >/dev/null 2>&1; sleep 1
    if adb_ shell dumpsys window 2>/dev/null | grep -qE 'mDreamingLockscreen=true|mShowingLockscreen=true'; then
        adb_ shell input swipe 540 1900 540 600 200 >/dev/null 2>&1; sleep 1
        adb_ shell input text "$TEST_PIN" >/dev/null 2>&1; sleep 1
        adb_ shell input keyevent 66 >/dev/null 2>&1; sleep 3
    fi
    sleep 2
}

reveal_starred_chip() {
    dump_ui || true
    grep -qF 'text="Starred"' "$TMP/ui.xml" 2>/dev/null && return 0
    local y w
    y=$(text_centre "Contacts" | awk '{print $2}')
    w=$(adb_ shell wm size 2>/dev/null | tr -d '\r' | sed -n 's/Physical size: \([0-9]*\)x.*/\1/p' | head -1)
    w=${w:-1080}
    [ -n "$y" ] || return 1
    adb_ shell input swipe $((w * 9 / 10)) "$y" $((w / 10)) "$y" 300 >/dev/null 2>&1
    sleep 1
    dump_ui || true
    grep -qF 'text="Starred"' "$TMP/ui.xml" 2>/dev/null
}

prior_show_in_main=$(pref_bool show_archived_in_main false)
prior_archive_lock=$(pref_bool archive_lock_enabled false)

info "Seed one archived (with a starred message) and one normal chat"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,archived,blocked,blocked_at,pinned,draft,draft_date,deleted_at,deleted_reason) VALUES('$ARCH_ADDR','$ARCH_ADDR','$ARCH_BODY',$TS,0,0,1,0,0,0,'',0,0,'manual');" >/dev/null
ARCH_CID=$(sql "SELECT id FROM conversations WHERE address='$ARCH_ADDR';")
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,archived,blocked,blocked_at,pinned,draft,draft_date,deleted_at,deleted_reason) VALUES('$NORMAL_ADDR','$NORMAL_ADDR','$NORMAL_BODY',$TS,0,0,0,0,0,0,'',0,0,'manual');" >/dev/null
NORMAL_CID=$(sql "SELECT id FROM conversations WHERE address='$NORMAL_ADDR';")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,starred) VALUES($ARCH_CID,'$ARCH_BODY',$((TS-1000)),0,'received','text',0);" >/dev/null
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,starred) VALUES($ARCH_CID,'$STAR_BODY',$TS,0,'received','text',1);" >/dev/null
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,starred) VALUES($NORMAL_CID,'$NORMAL_BODY',$TS,0,'received','text',0);" >/dev/null
if [ -n "$ARCH_CID" ] && [ -n "$NORMAL_CID" ]; then
    ok "seeded archived=$ARCH_CID normal=$NORMAL_CID"
else
    bad "could not seed conversations"; exit 1
fi

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
adb_ shell settings put system screen_off_timeout 2147483647 >/dev/null 2>&1 || true

info "A device credential is available for the archive prompt"
if [ "$had_credential" = 0 ]; then
    adb_ shell locksettings set-pin "$TEST_PIN" >/dev/null 2>&1; sleep 2
    ok "set a temporary screen lock"
else
    ok "device already had a screen lock; leaving it alone"
fi

info "Turn on Show archived in main and Archive Lock from settings"
if open_archiving_page; then
    if [ "$prior_show_in_main" != "true" ]; then
        if tap_switch "Show archived chats in main list"; then
            wait_pref show_archived_in_main true && ok "Show archived chats in main list enabled" \
                || bad "Show archived chats in main list did not persist"
        else
            bad "Show archived chats in main list switch not found"
        fi
    else
        ok "Show archived chats in main list already enabled"
    fi
    if [ "$prior_archive_lock" != "true" ]; then
        if tap_switch "Lock archived chats"; then
            if prompt_is_up; then
                enter_pin
                wait_pref archive_lock_enabled true && ok "Archive Lock enabled after PIN" \
                    || bad "Archive Lock did not persist after PIN"
            else
                bad "Archive Lock switch showed no PIN prompt"
            fi
        else
            bad "Lock archived chats switch not found"
        fi
    else
        ok "Archive Lock already enabled"
    fi
else
    bad "could not reach the Archiving settings page"
fi

info "Path 1: screen off while Archived is open re-arms the lock"
open_inbox
if tap_archived_button; then
    if prompt_is_up; then
        enter_pin
    fi
    if wait_contains "$ARCH_BODY" 10; then
        ok "Archived opened after PIN"
        capture "screen-off-1-archived-open"
    else
        bad "Archived list did not show the seeded chat after PIN"
    fi
    unlock_phone
    sleep 2
    if grep -q "BiometricPrompt" <<<"$(adb_ shell dumpsys window 2>/dev/null)" && prompt_still_up; then
        # A lingering app-level prompt is acceptable only if it covers content.
        enter_pin; sleep 2
    fi
    if ui_has_contains "$ARCH_BODY"; then
        bad "screen off left the sealed archived chat readable"
        capture "screen-off-2-still-visible"
    else
        ok "screen off closed the archived list (sealed content hidden)"
        capture "screen-off-2-locked"
    fi
else
    bad "Archived button not found"
fi

info "Path 3: Starred search hides hits from a sealed archived chat"
open_inbox
dump_ui
SEARCH=$(desc_centre "Search")
if [ -n "$SEARCH" ]; then
    set -- $SEARCH
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
    if reveal_starred_chip; then
        STAR=$(text_centre "Starred")
        if [ -n "$STAR" ]; then
            set -- $STAR
            adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
            if ui_has_contains "$STAR_BODY"; then
                bad "Starred scope exposed a message from the sealed archived chat"
                capture "starred-1-exposed"
            else
                ok "Starred scope shows no messages from the sealed archived chat"
                capture "starred-2-hidden"
            fi
        else
            bad "Starred chip has no centre"
        fi
    else
        bad "Starred scope chip not found"
    fi
else
    bad "Search icon not found"
fi

info "Path 2: sealed archived rows cannot be selected or bulk-deleted"
open_inbox
dump_ui
NORMAL_POS=$(center_of_contains "$NORMAL_BODY" 2>/dev/null || true)
if [ -n "$NORMAL_POS" ]; then
    set -- $NORMAL_POS
    adb_ shell input swipe "$1" "$2" "$1" "$2" 800 >/dev/null 2>&1; sleep 2
    dump_ui
    SELECT_MORE=$(text_centre "Select more")
    if [ -n "$SELECT_MORE" ]; then
        set -- $SELECT_MORE
        adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
        dump_ui
        if ui_has_text "1 selected"; then
            ok "long-press selection started with the normal row"
        else
            bad "selection did not start with 1 selected"
        fi
        LOCKED=$(center_of_contains "Locked chat" 2>/dev/null || true)
        if [ -n "$LOCKED" ]; then
            set -- $LOCKED
            adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
            dump_ui
            if ui_has_text "1 selected"; then
                ok "tapping the sealed row in selection mode did not select it"
            else
                bad "the sealed row joined the selection"
            fi
        else
            bad "sealed row is not shown as Locked chat in the main list"
        fi
        dump_ui
        ALL=$(desc_centre "Select all")
        if [ -n "$ALL" ]; then
            set -- $ALL
            adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
            dump_ui
            if ui_has_text "1 selected"; then
                ok "Select all excluded the sealed archived row"
            else
                bad "Select all included the sealed archived row"
            fi
            capture "select-1-count"
        else
            bad "Select all action not found"
        fi
        DEL=$(desc_centre "Delete")
        if [ -n "$DEL" ]; then
            set -- $DEL
            adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
            LEFT=$(sql "SELECT deleted_at FROM conversations WHERE address='$ARCH_ADDR';")
            if [ "$LEFT" = "0" ]; then
                ok "bulk delete left the sealed archived chat untouched"
            else
                bad "bulk delete removed the sealed archived chat (deleted_at=${LEFT:-missing})"
            fi
            capture "select-2-after-delete"
        else
            bad "Delete action not found"
        fi
    else
        bad "Select more row not found"
    fi
else
    bad "normal conversation row not found in the inbox"
fi

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
