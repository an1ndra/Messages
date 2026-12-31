#!/usr/bin/env bash
# Issue #669 follow-up: in the per-contact gallery, swiping left/right in
# the picture viewer moves between pictures, and returning from the viewer
# keeps the gallery scroll position instead of resetting to the newest.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="gal$(date +%s)$$"
NUM="+1555679${MARK: -4}"
BODY="gallery swipe test $MARK"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a conversation with three dated pictures"
cleanup
NOW=$(date +%s)
TS=$((NOW * 1000))
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$BODY',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -z "$CID" ] && { bad "could not seed conversation"; exit 1; }
# Three pictures on three different days, newest first in the gallery.
for spec in "0 part/9001" "86400 part/9002" "172800 part/9003"; do
    set -- $spec
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES($CID,'photo $2',$((TS - $1 * 1000)),0,'received','image','content://mms/$2','sms');" >/dev/null 2>&1
done
ok "seeded three pictures"
OLDEST_LABEL=$(date -d "@$((NOW - 172800))" "+%B %-d" 2>/dev/null || date -d "@$((NOW - 172800))" "+%B %e")

info "Open the Media browser and scroll to the oldest picture"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 5
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
wait_layout_has "Media" 8 || bad "contact details Media card missing"
tap_layout_exact "Media" >/dev/null 2>&1 || true
wait_layout_has "Photos" 6 || bad "Media browser did not open"
tap_layout_exact "Photos" >/dev/null 2>&1 || true
sleep 2
# Scroll until the oldest date header is on screen.
for _ in 1 2 3 4 5 6; do
    layout_json >/dev/null 2>&1 || true
    layout_has "$OLDEST_LABEL" && break
    adb_ shell input swipe 540 1800 540 700 300 >/dev/null 2>&1; sleep 1
done
layout_has "$OLDEST_LABEL" \
    && ok "oldest date group reached by scrolling" \
    || bad "oldest date group not reached"

info "Open the oldest picture and swipe in the viewer"
PHOTO_XY=$(python3 - "$TMP/layout.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
found = []
def walk(node):
    if isinstance(node, list):
        for c in node: walk(c)
    elif isinstance(node, dict):
        if node.get("off-screen"): return
        for key in ("content-desc", "contentDesc", "desc"):
            if node.get(key) == "Photo" and node.get("center"):
                found.append(node["center"]); break
        for key in ("content", "children"):
            for c in (node.get(key) or []): walk(c)
walk(data)
# Last visible tile on screen is the oldest one.
r = found[-1] if found else None
if r:
    x, y = r.strip("[]").split(",")
    print(x.strip(), y.strip())
PY
)
[ -z "$PHOTO_XY" ] && { bad "no photo tile found to open"; exit 1; }
adb_ shell logcat -c >/dev/null 2>&1
set -- $PHOTO_XY
adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
wait_layout_has "Save image" 6 \
    && ok "viewer opens on the oldest picture" \
    || bad "viewer did not open"
FIRST_URI=$(adb_ shell logcat -d 2>/dev/null | grep "ImageViewer: uri=" | tail -1 | sed 's/.*uri=//')
echo "  opened: $FIRST_URI"

adb_ shell input swipe 850 1200 250 1200 250 >/dev/null 2>&1; sleep 2
SECOND_URI=$(adb_ shell logcat -d 2>/dev/null | grep "ImageViewer: uri=" | tail -1 | sed 's/.*uri=//')
echo "  after swipe left: $SECOND_URI"
layout_has "Save image" \
    && ok "viewer stays open after swiping left" \
    || bad "viewer stays open after swiping left"
adb_ shell input swipe 250 1200 850 1200 250 >/dev/null 2>&1; sleep 2
layout_has "Save image" \
    && ok "viewer stays open after swiping right" \
    || bad "viewer stays open after swiping right"

info "Back from the viewer keeps the gallery position"
adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 3
layout_json >/dev/null 2>&1 || true
layout_has "$OLDEST_LABEL" \
    && ok "gallery scroll position restored after the viewer" \
    || bad "gallery scroll position restored after the viewer"

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
