#!/usr/bin/env bash
# Opening a chat must show the newest messages on the first frame, never the
# oldest history for a moment while an effect scrolls to the bottom.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

if ! command -v tesseract >/dev/null 2>&1; then
    echo "tesseract is required to inspect the recorded frames" >&2
    exit 1
fi

STAMP=$(date +%s)
NUM="+1555799$(printf '%04d' $((STAMP % 10000)))"
NAME="Open Flash $STAMP"
OLD="oldflash${STAMP}"
NEW="newflash${STAMP}"
NOW_MS=$(( STAMP * 1000 ))
VIDEO=/tmp/opencode/chat-open-flash.mp4
FRAMES=/tmp/opencode/chat-open-flash-frames
ORIG_ANIMATOR=""; ORIG_WINDOW=""; ORIG_TRANSITION=""

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    purge
    [ -n "$ORIG_ANIMATOR" ] && adb_ shell settings put global animator_duration_scale "$ORIG_ANIMATOR" >/dev/null 2>&1
    [ -n "$ORIG_WINDOW" ] && adb_ shell settings put global window_animation_scale "$ORIG_WINDOW" >/dev/null 2>&1
    [ -n "$ORIG_TRANSITION" ] && adb_ shell settings put global transition_animation_scale "$ORIG_TRANSITION" >/dev/null 2>&1
    adb_ shell rm -f /sdcard/chat-open-flash.mp4 >/dev/null 2>&1 || true
    rm -rf "$FRAMES" "$VIDEO" 2>/dev/null || true
}
trap cleanup EXIT

ORIG_ANIMATOR=$(adb_ shell settings get global animator_duration_scale 2>/dev/null | tr -d '\r')
ORIG_WINDOW=$(adb_ shell settings get global window_animation_scale 2>/dev/null | tr -d '\r')
ORIG_TRANSITION=$(adb_ shell settings get global transition_animation_scale 2>/dev/null | tr -d '\r')
adb_ shell settings put global animator_duration_scale 1 >/dev/null 2>&1
adb_ shell settings put global window_animation_scale 1 >/dev/null 2>&1
adb_ shell settings put global transition_animation_scale 1 >/dev/null 2>&1
adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"; sleep 1
purge

info "Seed a long thread whose oldest messages have a distinct marker"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM','$NAME','$NEW 200',$NOW_MS,0,1,'');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
if [ -z "$CID" ]; then bad "could not seed conversation"; exit 1; fi
for i in $(seq 1 200); do
    BODY="history message $i"
    if [ "$i" -le 6 ]; then BODY="$OLD $i"; fi
    if [ "$i" -eq 200 ]; then BODY="$NEW 200"; fi
    IS_ME=0; STATUS=received
    if [ $((i % 2)) -eq 0 ]; then IS_ME=1; STATUS=sent; fi
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$BODY',$((NOW_MS - (200 - i) * 86400000)),$IS_ME,'$STATUS','sms',-1,'$NUM');" >/dev/null
done
COUNT=$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id=$CID;")
if [ "$COUNT" = "200" ]; then
    ok "seeded 200 messages (old marker first, new marker last)"
else
    bad "seed expected 200 messages, found ${COUNT:-0}"
    exit 1
fi

info "Open the inbox, record, and open the chat"
for p in READ_SMS SEND_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done
adb_ shell "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
if ! wait_for_text "$NAME" 15; then
    bad "inbox did not show the seeded conversation"
    exit 1
fi
ok "inbox ready"
ROW=$(python3 - "$TMP/ui.xml" "$NAME" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
name = sys.argv[2]
for n in root.iter("node"):
    d = n.get("content-desc") or ""
    if name in d and n.get("class") == "android.widget.Button":
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PY
)
if [ -z "$ROW" ]; then bad "conversation row not found"; exit 1; fi
SIZE=$(adb_ shell wm size 2>/dev/null | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1)
REC_W=$(( ${SIZE%x*} / 2 )); REC_H=$(( ${SIZE#*x} / 2 ))
adb_ shell screenrecord --time-limit 3 --size "${REC_W}x${REC_H}" /sdcard/chat-open-flash.mp4 >/dev/null 2>&1 &
REC_PID=$!
sleep 0.5
adb_ shell input tap $ROW >/dev/null 2>&1
wait "$REC_PID" || true

adb_ pull /sdcard/chat-open-flash.mp4 "$VIDEO" >/dev/null 2>&1 || true
if [ ! -s "$VIDEO" ]; then
    bad "screen recording was not produced"
    exit 1
fi
mkdir -p "$FRAMES"
ffmpeg -loglevel error -i "$VIDEO" -vf fps=20 "$FRAMES/f%04d.png"
FRAME_COUNT=$(ls "$FRAMES"/*.png 2>/dev/null | wc -l | tr -d ' ')
if [ "${FRAME_COUNT:-0}" -ge 10 ]; then
    ok "captured $FRAME_COUNT frames while opening the chat"
else
    bad "too few recorded frames (${FRAME_COUNT:-0})"
fi

info "No recorded frame may show the oldest messages"
OLD_HIT=0
NEW_HIT=0
for f in "$FRAMES"/*.png; do
    TXT=$(tesseract "$f" stdout 2>/dev/null | tr '\n' ' ')
    if printf '%s' "$TXT" | grep -qi "$OLD"; then OLD_HIT=1; fi
    if printf '%s' "$TXT" | grep -qi "$NEW"; then NEW_HIT=1; fi
done
if [ "$OLD_HIT" = "0" ]; then
    ok "oldest-history marker never appeared during the open animation"
else
    bad "chat painted the oldest messages before jumping to the newest"
fi
if [ "$NEW_HIT" = "1" ]; then
    ok "newest-message marker was painted"
else
    bad "newest-message marker never appeared"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad "app crashed while opening the chat"
else
    ok "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
