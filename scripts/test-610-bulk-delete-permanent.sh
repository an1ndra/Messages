#!/usr/bin/env bash
# Regression for #610: deleting several conversations follows the
# permanent-delete setting, exactly like deleting one.
#
#   - Permanent delete ON  -> the batch is erased, the bar says "N conversations
#                             deleted" and offers no Undo (it used to promise a
#                             Trash move and a dead Undo).
#   - Permanent delete OFF -> the batch goes to Trash, the bar says "moved to
#                             trash" and Undo really restores it.
#
# Both conversation lists carry the bar, so the prefix is shared. The database
# is the authority on "erased" vs "trashed": a bar that lies looks identical in
# a dump, which is what #610 reported.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="bdp$(date +%s)$$"
A="+1555973${MARK: -4}"
B="+1555974${MARK: -4}"
C="+1555975${MARK: -4}"
D="+1555976${MARK: -4}"
TS=$(date +%s000)

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

# A pref that has never been written is absent from the XML, so a replace-only
# sed leaves the default in place. Pull the file, add or update the key, push it
# back; the app must be stopped or its cached copy wins on the next write.
PREF_FILE="$TMP/prefs.xml"
set_pref() {
    adb_ shell am force-stop "$PKG"; sleep 0.6
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" 2>/dev/null > "$PREF_FILE"
    python3 - "$PREF_FILE" "$1" "$2" <<'PY'
import re, sys
path, key, value = sys.argv[1:4]
try:
    data = open(path, encoding="utf-8").read()
except OSError:
    data = ""
if not data.strip():
    data = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
entry = f'    <boolean name="{key}" value="{value}" />'
data, hits = re.subn(rf'<boolean name="{re.escape(key)}" value="[^"]*"', entry.strip(), data)
if hits == 0:
    data = data.replace("</map>", entry + "\n</map>")
open(path, "w", encoding="utf-8").write(data)
PY
    adb_ shell "run-as $PKG sh -c 'cat > shared_prefs/messages_settings.xml'" \
        < "$PREF_FILE" 2>/dev/null || true
}

cleanup() {
    sql "DELETE FROM messages WHERE body LIKE '%$MARK%';" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address IN ('$A','$B','$C','$D');" >/dev/null 2>&1
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

# One conversation per address, newest first so the seeded rows sit at the top.
seed() {
    local addr="$1" tag="$2" cid
    sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$addr','$MARK-$tag','$MARK $tag',$TS,0);" >/dev/null 2>&1
    cid=$(sql "SELECT id FROM conversations WHERE address='$addr' ORDER BY id DESC LIMIT 1;")
    [ -n "$cid" ] || return 1
    sql "INSERT INTO messages(conversation_id,body,timestamp,status) VALUES($cid,'$MARK $tag',$TS,'received');" >/dev/null 2>&1
    echo "$cid"
}

conv_exists() { [ "$(sql "SELECT COUNT(*) FROM conversations WHERE id=$1;")" = "1" ]; }
conv_trashed() { [ "$(sql "SELECT deleted_at FROM conversations WHERE id=$1;")" != "0" ]; }
conv_live() { [ "$(sql "SELECT deleted_at FROM conversations WHERE id=$1;")" = "0" ]; }

launch_home() {
    adb_ shell am force-stop "$PKG"; sleep 0.8
    adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 5
}
relaunch_with_prefs() {
    adb_ shell am force-stop "$PKG"; sleep 0.8
    adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 5
}

NODE_CENTRE=$(cat <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8', errors='replace').read()
needle, exact, clickable = sys.argv[2], sys.argv[3] == "exact", sys.argv[4] == "clickable"
for m in re.finditer(r'<node\b[^>]*>', xml):
    tag = m.group(0)
    if clickable and 'clickable="true"' not in tag:
        continue
    if exact:
        hit = re.search(r'content-desc="([^"]*)"', tag)
        if not hit or hit.group(1) != needle:
            continue
    elif needle not in tag:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if b:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        raise SystemExit(0)
PY
)
row_centre() { python3 -c "$NODE_CENTRE" "$TMP/ui.xml" "$1" substring clickable; }
icon_centre() { python3 -c "$NODE_CENTRE" "$TMP/ui.xml" "$1" exact any; }

# Long-press the row whose label carries $1, then extend the selection with $2.
select_pair() {
    local first="$1" second="$2" pos
    pos=$(row_centre "$first")
    if [ -z "$pos" ]; then
        wait_for_text "$first" 8 || true
        pos=$(row_centre "$first")
    fi
    [ -n "$pos" ] || return 1
    set -- $pos
    adb_ shell input swipe "$1" "$2" "$1" "$2" 800 >/dev/null 2>&1
    sleep 2
    tap_text "Select more" >/dev/null 2>&1 || return 1
    sleep 2
    dump_ui || return 1
    grep -q 'text="1 selected"' "$TMP/ui.xml" || return 1
    pos=$(row_centre "$second")
    [ -n "$pos" ] || return 1
    set -- $pos
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1
    sleep 2
    dump_ui
    grep -q 'text="2 selected"' "$TMP/ui.xml"
}

# The bar's Delete action, not the action sheet's (the sheet is gone by now).
delete_selection() {
    local pos
    pos=$(icon_centre "Delete")
    [ -n "$pos" ] || return 1
    set -- $pos
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1
}

# The bar is the only place the outcome is visible, and it lives for a few
# seconds. Read it once, immediately, and record both the wording and whether
# Undo is offered: asserting the two separately races the timeout and turns a
# missing message into a false pass.
BAR_DELETED=$(res_string convo_deleted_count | sed 's/%1\$d/2/')
BAR_TRASHED=$(res_string convo_moved_to_trash_count | sed 's/%1\$d/2/')
[ -n "$BAR_DELETED" ] || BAR_DELETED="2 conversations deleted"
[ -n "$BAR_TRASHED" ] || BAR_TRASHED="2 conversations moved to trash"

capture_bar() {
    local i
    for i in $(seq 1 10); do
        dump_ui >/dev/null 2>&1 || true
        if grep -qF "$BAR_DELETED" "$TMP/ui.xml" 2>/dev/null; then
            BAR=deleted
        elif grep -qF "$BAR_TRASHED" "$TMP/ui.xml" 2>/dev/null; then
            BAR=trashed
        else
            sleep 0.6
            continue
        fi
        if grep -qE 'text="Undo"' "$TMP/ui.xml"; then BAR_UNDO=yes; else BAR_UNDO=no; fi
        return 0
    done
    return 1
}

# ---------------------------------------------------------------------------
# A fresh install has neither a database nor a prefs file until the app has run
# once; every sqlite and sed below depends on both existing.
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 6

info "A. Permanent delete ON erases the batch and the bar says so"
set_pref permanent_delete_enabled true
set_pref permanent_delete_warn true

CA=$(seed "$A" alpha)
CB=$(seed "$B" beta)
if [ -n "$CA" ] && [ -n "$CB" ] && conv_live "$CA" && conv_live "$CB"; then
    ok "seeded two conversations ($CA $CB)"
else
    bad "seeding failed"; echo ""; echo "=== RESULTS: $PASS passed, $FAIL failed ==="; exit 1
fi

launch_home
if wait_for_text "$MARK alpha" 10; then
    ok "both rows listed"
else
    bad "seeded rows are not on screen"
fi

if select_pair "$MARK alpha" "$MARK beta"; then
    ok "both conversations selected"
else
    bad "could not select both conversations"
fi

delete_selection || bad "no Delete action in the selection bar"
if capture_bar; then
    [ "$BAR" = "deleted" ] && ok "bar reports the erased batch (\"$BAR_DELETED\")" \
        || bad "bar calls an erased batch a Trash move (\"$BAR_TRASHED\")"
    [ "$BAR_UNDO" = "no" ] && ok "no Undo offered for an erased batch" \
        || bad "bar still offers Undo for an erased batch"
else
    bad "no snackbar after deleting the batch (expected \"$BAR_DELETED\")"
fi

for i in $(seq 1 8); do
    if ! conv_exists "$CA" && ! conv_exists "$CB"; then break; fi
    sleep 1
done
conv_exists "$CA" && bad "conversation A still in the database" || ok "conversation A erased"
conv_exists "$CB" && bad "conversation B still in the database" || ok "conversation B erased"

# ---------------------------------------------------------------------------
info "B. Permanent delete OFF trashes the batch and Undo restores it"
set_pref permanent_delete_enabled false

CC=$(seed "$C" gamma)
CD=$(seed "$D" delta)
if [ -n "$CC" ] && [ -n "$CD" ] && conv_live "$CC" && conv_live "$CD"; then
    ok "seeded two more conversations ($CC $CD)"
else
    bad "second seeding failed"
fi

relaunch_with_prefs
wait_for_text "$MARK gamma" 10 >/dev/null 2>&1 || true

if select_pair "$MARK gamma" "$MARK delta"; then
    ok "both conversations selected"
else
    bad "could not select the second pair"
fi

delete_selection || bad "no Delete action in the selection bar"
if capture_bar; then
    [ "$BAR" = "trashed" ] && ok "bar reports the Trash move (\"$BAR_TRASHED\")" \
        || bad "bar calls a Trash move a deletion"
    # The rows are moved before the bar is drawn, so this is one query each; it
    # has to happen before Undo, which is what flips them back.
    conv_trashed "$CC" && ok "conversation C in Trash" || bad "conversation C not trashed"
    conv_trashed "$CD" && ok "conversation D in Trash" || bad "conversation D not trashed"
    if [ "$BAR_UNDO" = "yes" ]; then
        ok "Undo offered for a Trash move"
        if tap_text "Undo" >/dev/null 2>&1; then
            sleep 2
            conv_live "$CC" && conv_live "$CD" && ok "Undo restored both conversations" \
                || bad "Undo did not restore the batch"
        else
            bad "Undo could not be tapped before it expired"
        fi
    else
        bad "Undo missing for a Trash move"
    fi
else
    bad "no snackbar after deleting the batch (expected \"$BAR_TRASHED\")"
fi

# ---------------------------------------------------------------------------
info "Restoring defaults"
set_pref permanent_delete_enabled false
set_pref permanent_delete_warn true

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
