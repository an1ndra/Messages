#!/usr/bin/env bash
# Issue #669: the contact details page shows the Google Messages-style Images
# card — header with count and chevron plus a horizontal photo strip. Tapping
# the header opens the Media browser (Video / Photos / Audio tabs); text and
# locked media stay out, the section disappears when MMS is disabled, and
# tapping a photo opens the full viewer.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="gal$(date +%s)$$"
NUM="+1555679${MARK: -4}"
PREFS="/data/data/$PKG/shared_prefs/messages_settings.xml"
BODY="gallery test $MARK"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ -f "$TMP/prefs.backup.xml" ]; then
        adb_ shell "cat > $PREFS" < "$TMP/prefs.backup.xml" >/dev/null 2>&1 || true
        rm -f "$TMP/prefs.backup.xml"
    fi
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a conversation with pictures, a video, audio and text"
cleanup
TS=$(date +%s000)
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$BODY',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -z "$CID" ] && { bad "could not seed conversation"; exit 1; }
add_msg() {
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES($CID,'$1',$((TS + $3)),0,'received','$2','content://mms/part/$3','sms');" >/dev/null 2>&1
}
add_msg "text $MARK" "text" 10
add_msg "first photo" "image" 20
add_msg "clip" "video" 30
add_msg "voice note" "audio" 40
add_msg "second photo" "image" 50
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport,locked) VALUES($CID,'locked photo',$((TS + 60)),0,'received','image','content://mms/part/60','sms',1);" >/dev/null 2>&1
ok "seeded 4 visible media attachments, one locked photo and one text message"

count_desc() {
    layout_json || return 1
    python3 - "$TMP/layout.json" "$1" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
want = sys.argv[2]
count = 0
def walk(node):
    global count
    if isinstance(node, list):
        for c in node: walk(c)
    elif isinstance(node, dict):
        if node.get("off-screen"): return
        for key in ("content-desc", "contentDesc", "desc"):
            if node.get(key) == want and node.get("bounds"):
                count += 1
                break
        for key in ("content", "children"):
            for c in (node.get(key) or []): walk(c)
walk(data)
print(count)
PY
}

info "Open contact details from the chat"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 5
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
wait_layout_has "Media" 8 \
    && ok "contact details shows the Media card" \
    || bad "Media card missing"
if layout_has "Photos" || layout_has "Audio"; then
    bad "media tabs leaked onto the contact details page"
else
    ok "contact details shows only the Media preview card"
fi

info "Media card previews visual media only (videos and photos; sound lives in the Media browser)"
PHOTOS=$(count_desc "Photo" || true)
VIDEOS=$(count_desc "Video" || true)
AUDIOS=$(count_desc "Voice message" || true)
echo "  Images card: photos=${PHOTOS:-0} videos=${VIDEOS:-0} audio=${AUDIOS:-0}"
[ "$PHOTOS" = "2" ] && ok "two photo thumbnails are shown in the Media card (locked photo hidden)" || bad "expected 2 photo tiles (locked hidden), found ${PHOTOS:-0}"
[ "$VIDEOS" = "1" ] && [ "$AUDIOS" = "0" ] \
    && ok "details card shows the visual preview strip, not sound" \
    || bad "Media card visual preview wrong (videos=${VIDEOS:-0} audio=${AUDIOS:-0})"
if layout_has "text $MARK"; then
    bad "a plain text message leaked into the media gallery"
else
    ok "plain text message is not in the gallery"
fi

info "Tapping the Media header opens the Media browser"
tap_layout_exact "Media" >/dev/null 2>&1 || true
wait_layout_has "Photos" 6 \
    && ok "Media browser opens from the Media card" \
    || bad "Media browser did not open"
if layout_has "Video" && layout_has "Photos" && layout_has "Audio"; then
    ok "Media browser has Video, Photos and Audio tabs"
else
    bad "Media browser tabs are missing"
fi
tap_layout_exact "Video" >/dev/null 2>&1 || true
sleep 2
VIDEOS=$(count_desc "Video" || true)
[ "$VIDEOS" = "1" ] && ok "Video tab shows the video" || bad "Video tab wrong (videos=${VIDEOS:-0})"
tap_layout_exact "Audio" >/dev/null 2>&1 || true
sleep 2
AUDIOS=$(count_desc "Voice message" || true)
[ "$AUDIOS" = "1" ] && ok "Audio tab shows the voice message" || bad "Audio tab wrong (audio=${AUDIOS:-0})"

info "Tapping a photo inside the Media browser opens the viewer immediately"
tap_layout_exact "Photos" >/dev/null 2>&1 || true
sleep 2
layout_json >/dev/null 2>&1 || true
PHOTO_XY=$(python3 - "$TMP/layout.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
def walk(node):
    if isinstance(node, list):
        for c in node:
            r = walk(c)
            if r: return r
    elif isinstance(node, dict):
        if node.get("off-screen"): return None
        for key in ("content-desc", "contentDesc", "desc"):
            if node.get(key) == "Photo" and node.get("center"):
                return node["center"]
        for key in ("content", "children"):
            for c in (node.get(key) or []):
                r = walk(c)
                if r: return r
    return None
r = walk(data)
if r:
    x, y = r.strip("[]").split(",")
    print(x.strip(), y.strip())
PY
)
if [ -n "$PHOTO_XY" ]; then
    set -- $PHOTO_XY
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1
    sleep 2
    wait_layout_has "Save image" 6 \
        && ok "tapping a photo in the Media browser opens the image viewer" \
        || bad "Media browser photo did not open the viewer"
    adb_ shell input keyevent 4 >/dev/null 2>&1
    sleep 2
    if layout_has "Photos" && layout_has "Audio"; then
        ok "closing the viewer returns to the Media browser"
    else
        bad "closing the viewer left the Media browser"
    fi
else
    bad "could not locate a photo tile in the Media browser"
fi

info "Tap a photo thumbnail to open the viewer"
PHOTO_XY=$(python3 - "$TMP/layout.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
def walk(node):
    if isinstance(node, list):
        for c in node:
            r = walk(c)
            if r: return r
    elif isinstance(node, dict):
        if node.get("off-screen"): return None
        for key in ("content-desc", "contentDesc", "desc"):
            if node.get(key) == "Photo" and node.get("center"):
                return node["center"]
        for key in ("content", "children"):
            for c in (node.get(key) or []):
                r = walk(c)
                if r: return r
    return None
r = walk(data)
if r:
    x, y = r.strip("[]").split(",")
    print(x.strip(), y.strip())
PY
)
if [ -n "$PHOTO_XY" ]; then
    set -- $PHOTO_XY
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1
    sleep 2
    wait_layout_has "Save image" 6 \
        && ok "tapping a photo opens the image viewer" \
        || bad "tapping a photo did not open the viewer"
    adb_ shell input keyevent 4 >/dev/null 2>&1
    sleep 1
else
    bad "could not locate a photo tile"
fi

info "With MMS disabled the media section is hidden"
adb_ shell "cat $PREFS" 2>/dev/null | tr -d '\r' > "$TMP/prefs.xml"
if [ -s "$TMP/prefs.xml" ]; then
    cp "$TMP/prefs.xml" "$TMP/prefs.backup.xml"
else
    printf '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n</map>\n' > "$TMP/prefs.xml"
    cp "$TMP/prefs.xml" "$TMP/prefs.backup.xml"
fi
python3 - "$TMP/prefs.xml" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p).read()
if re.search(r'name="mms_enabled"', s):
    s = re.sub(r'(name="mms_enabled" value=")[^"]*', r'\g<1>false', s)
else:
    s = s.replace('</map>', '    <boolean name="mms_enabled" value="false" />\n</map>')
open(p, 'w').write(s)
PY
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell "cat > $PREFS" < "$TMP/prefs.xml" >/dev/null 2>&1
sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 5
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
sleep 2
HIDDEN_PHOTOS=$(count_desc "Photo" || true)
if layout_has "Photos" || layout_has "Video" || layout_has "Audio" || layout_has "Media"; then
    bad "media card is still shown with MMS disabled"
elif [ "${HIDDEN_PHOTOS:-0}" != "0" ]; then
    bad "media tiles are still shown with MMS disabled"
else
    ok "media section is hidden when MMS is disabled"
fi
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell "cat > $PREFS" < "$TMP/prefs.backup.xml" >/dev/null 2>&1
rm -f "$TMP/prefs.backup.xml"

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
