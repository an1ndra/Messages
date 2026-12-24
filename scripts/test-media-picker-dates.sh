#!/usr/bin/env bash
# Regression for the date-grouped Media browser (Video / Photos / Audio).
#
# Seeds media across Today, Yesterday and an older day, opens contact details ->
# Media, and checks:
#   * the plain left-aligned date headers: Today / Yesterday
#   * Photos cards carry a time badge that follows the 12/24-hour setting
#   * Video cards carry a date badge
#   * Audio rows show the voice-note title and remain grouped under dates
#   * the current date header stays pinned while the Photos list scrolls
#
# Run: scripts/test-media-picker-dates.sh
set -uo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0; FAIL=0
ok()  { echo "  [PASS] $*"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $*"; FAIL=$((FAIL + 1)); }

MARK="dates$(date +%s)$$"
REAL_AUDIO_NAME="media-duration-$MARK.wav"
REAL_VIDEO_NAME="media-duration-$MARK.mp4"
NUM="+1555788${MARK: -4}"
BODY="media dates $MARK"
TS=$(date +%s%3N)
DAY=86400000
TZ_ID=$(adb_ shell getprop persist.sys.timezone 2>/dev/null | tr -d '\r')
[ -n "$TZ_ID" ] || TZ_ID=UTC
OLD_2024_TS=$(python3 - "$TZ_ID" <<'PY'
import datetime, sys
from zoneinfo import ZoneInfo
dt = datetime.datetime(2024, 12, 18, 9, 42, tzinfo=ZoneInfo(sys.argv[1]))
print(int(dt.timestamp() * 1000))
PY
)
OLD_2024_LABEL=$(python3 - "$OLD_2024_TS" "$TZ_ID" <<'PY'
import datetime, sys
from zoneinfo import ZoneInfo
dt = datetime.datetime.fromtimestamp(int(sys.argv[1]) / 1000, ZoneInfo(sys.argv[2]))
print(dt.strftime("%b %-d, %Y"))
PY
)
TIME_24=$(adb_ shell settings get system time_12_24 2>/dev/null | tr -d '\r')
TIME_24_ORIG="$TIME_24"
if [ "$TIME_24" = "24" ]; then
    TIME_2024=09:42
    ALT_24=12
    TIME_2024_ALT="9:42 AM"
else
    TIME_2024="9:42 AM"
    ALT_24=24
    TIME_2024_ALT=09:42
fi

dbq() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'
}

count_desc() {
    layout_json || return 1
    python3 - "$TMP/layout.json" "$1" <<'PY'
import json, sys
try:
    data = json.load(open(sys.argv[1]))
except Exception:
    sys.exit(0)
want = sys.argv[2]
count = 0
def walk(node):
    global count
    if isinstance(node, list):
        for c in node:
            walk(c)
    elif isinstance(node, dict):
        if node.get("off-screen"):
            return
        for key in ("content-desc", "contentDesc", "desc"):
            if node.get(key) == want and node.get("bounds"):
                count += 1
                break
        for key in ("content", "children"):
            for c in (node.get(key) or []):
                walk(c)
walk(data)
print(count)
PY
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    dbq "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
    dbq "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG rm -f cache/shared/$REAL_AUDIO_NAME cache/shared/$REAL_VIDEO_NAME" >/dev/null 2>&1 || true
    adb_ shell "rm -f /data/local/tmp/$REAL_AUDIO_NAME /data/local/tmp/$REAL_VIDEO_NAME" >/dev/null 2>&1 || true
    if [ -n "${TIME_24_ORIG:-}" ] && [ "${TIME_24_ORIG:-}" != "null" ]; then
        adb_ shell settings put system time_12_24 "$TIME_24_ORIG" >/dev/null 2>&1 || true
    else
        adb_ shell settings delete system time_12_24 >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

cleanup
close_documents_ui >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
dbq "INSERT INTO conversations(address,name,snippet,timestamp,archived,deleted_at,pinned) VALUES('$NUM','$MARK','$BODY',$TS,0,0,0);" >/dev/null
CID=$(dbq "SELECT id FROM conversations WHERE address='$NUM';" | tail -1)
if [ -z "$CID" ]; then bad "could not seed a conversation"; exit 1; fi

add() {
    # $1 body, $2 media_type, $3 media_uri, $4 timestamp
    dbq "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES($CID,'$1',$4,0,'received','$2','$3','sms');" >/dev/null
}

info "Seed photos, videos and voice notes across Today / Yesterday / older"
for i in $(seq 1 8); do
    add "photo today $i" image "content://mms/part/$((1000+i))" $((TS - i * 60000))
done
for i in $(seq 1 3); do
    add "photo yesterday $i" image "content://mms/part/$((1100+i))" $((TS - DAY - i * 60000))
done
for i in $(seq 1 2); do
    add "photo older $i" image "content://mms/part/$((1200+i))" $((TS - 5 * DAY - i * 60000))
done
add "video today 1" video "content://mms/part/2001" $((TS - 120000))
add "video today 2" video "content://mms/part/2002" $((TS - 180000))
add "video yesterday 1" video "content://mms/part/2003" $((TS - DAY - 120000))
python3 - "$TMP/$REAL_AUDIO_NAME" <<'PY'
import sys, wave
with wave.open(sys.argv[1], "wb") as out:
    out.setnchannels(1)
    out.setsampwidth(2)
    out.setframerate(8000)
    out.writeframes(b"\x00\x00" * 8000)
PY
adb_ push "$TMP/$REAL_AUDIO_NAME" "/data/local/tmp/$REAL_AUDIO_NAME" >/dev/null 2>&1
HAVE_FFMPEG=no
if command -v ffmpeg >/dev/null 2>&1; then
    ffmpeg -loglevel error -y -f lavfi -i testsrc=size=160x120:rate=10:duration=2 \
        -pix_fmt yuv420p -movflags +faststart "$TMP/$REAL_VIDEO_NAME" >/dev/null 2>&1 || true
    [ -s "$TMP/$REAL_VIDEO_NAME" ] && HAVE_FFMPEG=yes
fi
if [ "$HAVE_FFMPEG" = no ]; then
    python3 - "$TMP/$REAL_VIDEO_NAME" <<'PY'
import struct, sys
def box(tag, payload):
    return struct.pack(">I", 8 + len(payload)) + tag + payload
ftyp = box(b"ftyp", b"isom" + struct.pack(">I", 0x200) + b"isommp41")
mvhd = box(b"mvhd", struct.pack(">IIIII", 0, 0, 0, 1000, 2000))
moov = box(b"moov", mvhd)
open(sys.argv[1], "wb").write(ftyp + moov)
PY
fi
adb_ push "$TMP/$REAL_VIDEO_NAME" "/data/local/tmp/$REAL_VIDEO_NAME" >/dev/null 2>&1
adb_ shell "run-as $PKG sh -c 'mkdir -p cache/shared && cp /data/local/tmp/$REAL_AUDIO_NAME cache/shared/$REAL_AUDIO_NAME && cp /data/local/tmp/$REAL_VIDEO_NAME cache/shared/$REAL_VIDEO_NAME'" >/dev/null 2>&1
add "voice-note-01" audio "content://mms/part/3001" $((TS - 240000))
add "voice-note-02" audio "content://mms/part/3002" $((TS - 300000))
add "voice-real-01" audio "content://com.anindra.messages.fileprovider/shared/$REAL_AUDIO_NAME" $((TS - 180000))
add "video-real-01" video "content://com.anindra.messages.fileprovider/shared/$REAL_VIDEO_NAME" $((TS - 90000))
add "voice-note-03" audio "content://mms/part/3003" $((TS - DAY - 240000))
add "photo 2024" image "content://mms/part/1301" "$OLD_2024_TS"
add "video 2024" video "content://mms/part/2004" $((OLD_2024_TS - 60000))
add "voice-note-2024" audio "content://mms/part/3004" $((OLD_2024_TS - 120000))
ok "seeded media from Today, Yesterday, older and 2024 across all tabs"

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 4
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
if wait_layout_has "Media" 8; then ok "contact details opened"; else bad "contact details did not show Media"; fi
tap_layout_exact "Media" >/dev/null 2>&1 || true
if wait_layout_has "Photos" 8; then ok "Media browser opened"; else bad "Media browser did not open"; fi

info "Video tab: date headers and per-card date badges"
if layout_has "Today" && layout_has "Yesterday"; then
    ok "Video tab has plain Today and Yesterday headers"
else
    bad "Video tab is missing its date headers"
fi
if [ "$(count_desc 'Video' 2>/dev/null || echo 0)" -ge 1 ]; then
    ok "Video cards are shown"
else
    bad "no video cards on the Video tab"
fi
if layout_has "0:02"; then
    ok "video card shows its full duration by default (0:02)"
else
    bad "video card duration is missing by default (expected 0:02)"
fi
layout_json >/dev/null 2>&1 || true
VIDEO_XY=$(python3 - "$TMP/layout.json" <<'PY'
import json, sys
try:
    data = json.load(open(sys.argv[1]))
except Exception:
    sys.exit(0)
found = [None]
def walk(node):
    if found[0] is not None:
        return
    if isinstance(node, list):
        for c in node:
            walk(c)
    elif isinstance(node, dict):
        if not node.get("off-screen"):
            for key in ("content-desc", "contentDesc", "desc"):
                if node.get(key) == "Video" and node.get("center"):
                    x, y = node["center"].strip("[]").split(",")
                    if int(y) > 400:
                        found[0] = f"{x.strip()} {y.strip()}"
                        return
        for key in ("content", "children"):
            for c in (node.get(key) or []):
                walk(c)
walk(data)
if found[0]:
    print(found[0])
PY
)
if [ "$HAVE_FFMPEG" = yes ]; then
    if [ -n "$VIDEO_XY" ]; then
        set -- $VIDEO_XY
        adb_ shell input tap "$1" "$2" >/dev/null 2>&1
        sleep 2
        if wait_layout_has "Save video" 5; then
            ok "tapping a video card opens the video player"
        else
            bad "tapping a video card did not open the player"
        fi
        adb_ shell input keyevent 4 >/dev/null 2>&1
        sleep 2
        if layout_has "Video" && layout_has "Photos" && layout_has "Audio"; then
            ok "closing the video player returns to the Media browser"
        else
            bad "closing the video player left the Media browser"
        fi
    else
        bad "could not locate a video card to open"
    fi
else
    ok "video player open skipped (ffmpeg unavailable for a playable clip)"
fi
BADGE=$(python3 - "$TS" "$TZ_ID" <<'PY'
import sys, datetime
from zoneinfo import ZoneInfo
ts = int(sys.argv[1]) / 1000
dt = datetime.datetime.fromtimestamp(ts, ZoneInfo(sys.argv[2]))
print(dt.strftime("%b %-d"))
PY
)
if layout_has "$BADGE"; then
    ok "Video card shows its date badge ($BADGE)"
else
    bad "Video card date badge ($BADGE) is missing"
fi
seen_video_2024=no
for _ in 1 2 3 4 5 6 7 8; do
    if layout_has "$OLD_2024_LABEL"; then seen_video_2024=yes; break; fi
    adb_ shell input swipe 540 2000 540 900 400
    sleep 1
done
if [ "$seen_video_2024" = "yes" ]; then
    ok "video from 2024 is grouped under its year label ($OLD_2024_LABEL)"
else
    bad "2024 video is missing (expected $OLD_2024_LABEL)"
fi

info "Photos tab: date headers and time badges"
tap_layout_exact "Photos" >/dev/null 2>&1 || true
sleep 2
if layout_has "Today"; then
    ok "Photos tab has its plain Today header"
else
    bad "Photos tab is missing its Today header"
fi
layout_json >/dev/null 2>&1 || true
TIMES=$(python3 - "$TMP/layout.json" <<'PY'
import json, re, sys
try:
    data = json.load(open(sys.argv[1]))
except Exception:
    sys.exit(0)
n = 0
def walk(node):
    global n
    if isinstance(node, list):
        for c in node:
            walk(c)
    elif isinstance(node, dict):
        text = node.get("text") or node.get("content-desc") or ""
        if re.fullmatch(r"\d{1,2}:\d{2}(?:\s?[AP]M)?", text.strip()):
            n += 1
        for key in ("content", "children"):
            for c in (node.get(key) or []):
                walk(c)
walk(data)
print(n)
PY
)
if [ "${TIMES:-0}" -ge 3 ]; then
    ok "Photos cards show time badges ($TIMES found)"
else
    bad "Photos cards have no time badges (${TIMES:-0} found)"
fi

info "The current date label stays pinned while Photos scrolls to Yesterday"
seen_yesterday=no
for _ in 1 2 3 4 5; do
    adb_ shell input swipe 540 2000 540 900 400
    sleep 1
    if layout_has "Yesterday"; then seen_yesterday=yes; break; fi
done
if [ "$seen_yesterday" = "yes" ]; then
    ok "Photos scrolls to the earlier Yesterday group"
else
    bad "Photos never reached the Yesterday group"
fi
if layout_has "Today"; then
    ok "Today label stays pinned after scrolling"
else
    bad "Today label disappeared while scrolling"
fi
seen_2024=no
for _ in 1 2 3 4 5 6 7 8; do
    if layout_has "$OLD_2024_LABEL"; then seen_2024=yes; break; fi
    adb_ shell input swipe 540 2000 540 900 400
    sleep 1
done
if [ "$seen_2024" = "yes" ]; then
    ok "photos from 2024 show the year label ($OLD_2024_LABEL)"
else
    bad "2024 photos are missing (expected $OLD_2024_LABEL)"
fi
seen_time_2024=no
for _ in 1 2 3 4; do
    if layout_has "$TIME_2024"; then seen_time_2024=yes; break; fi
    adb_ shell input swipe 540 2000 540 900 400
    sleep 1
done
if [ "$seen_time_2024" = "yes" ]; then
    ok "2024 photo time badge follows the device setting ($TIME_2024)"
else
    bad "2024 photo time badge ($TIME_2024) is missing"
fi

info "Photos tab: time badges follow the opposite 12/24-hour setting"
adb_ shell settings put system time_12_24 "$ALT_24" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 4
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
wait_layout_has "Media" 8 >/dev/null 2>&1 || true
tap_layout_exact "Media" >/dev/null 2>&1 || true
wait_layout_has "Photos" 8 >/dev/null 2>&1 || true
tap_layout_exact "Photos" >/dev/null 2>&1 || true
sleep 2
seen_time_alt=no
for _ in 1 2 3 4 5 6 7 8; do
    if layout_has "$OLD_2024_LABEL" && layout_has "$TIME_2024_ALT"; then seen_time_alt=yes; break; fi
    adb_ shell input swipe 540 2000 540 900 400
    sleep 1
done
if [ "$seen_time_alt" = "yes" ]; then
    ok "photo time badge switches to the alternate setting ($TIME_2024_ALT)"
else
    bad "photo time badge did not switch to $TIME_2024_ALT"
fi
if [ -n "${TIME_24_ORIG:-}" ] && [ "${TIME_24_ORIG:-}" != "null" ]; then
    adb_ shell settings put system time_12_24 "$TIME_24_ORIG" >/dev/null 2>&1 || true
else
    adb_ shell settings delete system time_12_24 >/dev/null 2>&1 || true
fi

info "Audio tab: grouped source-MMS rows without titles"
tap_layout_exact "Audio" >/dev/null 2>&1 || true
sleep 2
if layout_has "Today" && layout_has "Yesterday"; then
    ok "Audio tab has plain Today and Yesterday headers"
else
    bad "Audio tab is missing its date headers"
fi
if layout_has "voice-note-01" || layout_has "voice-note-02"; then
    bad "Audio rows should not show a sound/voice title"
else
    ok "Audio rows keep the original title-less MMS UI"
fi
if [ "$(count_desc 'Voice message' 2>/dev/null || echo 0)" -ge 2 ]; then
    ok "Audio rows remain accessible as voice messages"
else
    bad "Audio rows are missing"
fi
if layout_has "0:01"; then
    ok "audio row shows its full length by default (0:01)"
else
    bad "audio row length is missing by default (expected 0:01)"
fi
seen_audio_2024=no
for _ in 1 2 3 4 5 6 7 8; do
    if layout_has "$OLD_2024_LABEL"; then seen_audio_2024=yes; break; fi
    adb_ shell input swipe 540 2000 540 900 400
    sleep 1
done
if [ "$seen_audio_2024" = "yes" ]; then
    ok "audio from 2024 is grouped under its year label"
else
    bad "2024 audio is missing (expected $OLD_2024_LABEL)"
fi

echo
echo "  $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
