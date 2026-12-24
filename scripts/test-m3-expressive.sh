#!/usr/bin/env bash
# Regression for the M3 Expressive components on the stable Material 3 stack:
#   - the Spam & blocked / Trash Conversations/Messages switcher is a
#     single-select connected tab row (selected semantics, equal-width buttons);
#   - message selection is a HorizontalFloatingToolbar docked at the bottom,
#     replacing the composer while selection is active.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

NUM="+15558889999"
TOKEN="EXPTOKEN"
NOW=$(date +%s)

local_query(){ adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
cleanup_messages(){
  local_query "DELETE FROM messages WHERE body LIKE '%$TOKEN%'; DELETE FROM conversations WHERE REPLACE(address,'+','') LIKE '%1555888999%'; DELETE FROM participants WHERE REPLACE(normalized_destination,'+','') LIKE '%1555888999%';" >/dev/null 2>&1 || true
}
cleanup() { cleanup_messages; adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true; }
trap cleanup EXIT

seed_chat(){
  cleanup_messages
  local_query "INSERT INTO conversations(address,name,snippet,timestamp) VALUES('$NUM','EXPTOKEN','EXPTOKEN three',${NOW}000);" >/dev/null 2>&1
  local cid
  cid=$(local_query "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
  [ -z "$cid" ] && return 1
  local t body
  for body in "EXPTOKEN one" "EXPTOKEN two" "EXPTOKEN three"; do
    t=$((NOW + RANDOM % 600))
    local_query "INSERT INTO messages(conversation_id,body,timestamp,is_me,status) VALUES($cid,'$body',${t}000,0,'received');" >/dev/null 2>&1
  done
  [ "$(local_query "SELECT COUNT(*) FROM messages WHERE conversation_id=$cid;")" -eq 3 ]
}
long_press_bubble(){
  local q b x1 y1 y2 lx ly i
  q=$(re_escape "$1")
  for i in 1 2 3; do dump_ui && break; sleep 1; done
  b=$(grep -oE "(text|content-desc)=\"[^\"]*$q[^\"]*\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" \
      "$TMP/ui.xml" 2>/dev/null | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1)
  [ -z "$b" ] && return 1
  x1=$(sed -E 's/\[([0-9]+),([0-9]+)\].*/\1/' <<< "$b")
  y1=$(sed -E 's/\[[0-9]+,([0-9]+)\].*/\1/' <<< "$b")
  y2=$(sed -E 's/.*\]\[[0-9]+,([0-9]+)\]/\1/' <<< "$b")
  lx=$((x1 - 25)); [ $lx -lt 32 ] && lx=32
  ly=$(( (y1 + y2) / 2 ))
  adb_ shell input swipe $lx $ly $lx $ly 800
  sleep 1.5
}
has_desc(){ dump_ui >/dev/null 2>&1; grep -q "content-desc=\"$1\"" "$TMP/ui.xml"; }
# Top edge (y1) of the first node matching a content-desc, empty when absent.
desc_top(){
  dump_ui >/dev/null 2>&1
  grep -oE "content-desc=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" "$TMP/ui.xml" 2>/dev/null \
    | head -1 | sed -E 's/.*bounds="\[[0-9]+,([0-9]+)\].*/\1/'
}
screen_h(){ adb_ shell wm size 2>/dev/null | grep -oE '[0-9]+x[0-9]+' | head -1 | sed 's/.*x//'; }

# Prints true|false for the selected node whose label is $1.
selected_state() {
    python3 - "$1" "$TMP/ui.xml" <<'PY'
import re, sys
label, path = sys.argv[1], sys.argv[2]
try:
    x = open(path, errors="replace").read()
except OSError:
    print(""); raise SystemExit
for m in re.finditer(r'<node[^>]*selected="(true|false)"[^>]*>', x):
    seg = x[m.end():m.end() + 500]
    lab = re.search(r'text="([^"]+)"', seg)
    if lab and lab.group(1) == label:
        last = m.group(1)
if 'last' in dir():
    print(last)
PY
}

open_spam_folder() {
    local label; label=$(res_string conversations_spam_blocked); [ -z "$label" ] && label="Blocked"
    adb_ shell am force-stop "$PKG"; sleep 1
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1; sleep 3
    local i c
    for i in $(seq 1 8); do
        dump_ui
        grep -qF "text=\"$label\"" "$TMP/ui.xml" && break
        adb_ shell input swipe 540 1700 540 900 300 >/dev/null 2>&1; sleep 0.7
    done
    c=$(center_of_contains "$label") || return 1
    adb_ shell input tap $c; sleep 2
}

info "Cold launch"
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 6
dump_ui
grep -q 'text="Messages"' "$TMP/ui.xml" \
    && ok "app boots and renders the main list" \
    || bad "app did not render the main list"

info "Settings > Blocked uses the single-select tab row"
open_spam_folder || { bad "Blocked screen not reachable"; echo ""; echo "=== RESULTS: $PASS passed, $FAIL failed ==="; exit 1; }
dump_ui
grep -q 'text="Conversations"' "$TMP/ui.xml" && grep -q 'text="Messages"' "$TMP/ui.xml" \
    && ok "both tab labels rendered" \
    || bad "tab labels missing"

info "Tabs behave as a single-select group"
[ "$(selected_state Conversations)" = "true" ] \
    && ok "Conversations selected by default" \
    || bad "Conversations not selected by default"
[ "$(selected_state Messages)" = "false" ] \
    && ok "Messages unselected by default" \
    || bad "Messages unexpectedly selected"
tap_text "Messages" >/dev/null 2>&1; sleep 1.5
dump_ui
[ "$(selected_state Messages)" = "true" ] \
    && ok "tapping Messages selects it" \
    || bad "Messages did not become selected"
[ "$(selected_state Conversations)" = "false" ] \
    && ok "Conversations deselected" \
    || bad "Conversations stayed selected"

info "Message selection is a floating toolbar at the bottom, composer hidden"
ATTACH=$(res_string icon_attach)
seed_chat || bad "could not seed the conversation"
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null; sleep 4
has_desc "$ATTACH" && ok "composer (Attach) showing before selection" || bad "Attach missing before selection"
long_press_bubble "$TOKEN" || bad "could not long-press a bubble"
has_desc "Cancel selection" && ok "selection toolbar shown" || bad "selection toolbar missing"
has_desc "Copy" && ok "Copy action in the floating toolbar" || bad "Copy missing"
has_desc "More options" && ok "More action in the floating toolbar" || bad "More missing"
TOP=$(desc_top "Cancel selection")
H=$(screen_h)
if [ -n "$TOP" ] && [ -n "$H" ] && [ "$TOP" -gt $((H / 2)) ]; then
  ok "selection toolbar docked in the lower half (top=$TOP of $H)"
else
  bad "selection toolbar not in the lower half (top=$TOP height=$H)"
fi
has_desc "$ATTACH" && bad "composer (Attach) still showing during selection" || ok "composer hidden during selection"

info "X exits selection and the composer returns"
c=$(center_of_contains "Cancel selection") || c=""
[ -n "$c" ] && adb_ shell input tap $c; sleep 1.2
has_desc "Cancel selection" && bad "toolbar still visible after X" || ok "X exits selection mode"
has_desc "$ATTACH" && ok "composer (Attach) back after selection" || bad "Attach missing after selection"

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
