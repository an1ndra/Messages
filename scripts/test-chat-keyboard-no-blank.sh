#!/usr/bin/env bash
# Opening the keyboard must not leave the chat thread blank or faded while the
# LazyColumn viewport changes. The short conversation below keeps blue outgoing
# bubbles on screen; every video frame while the chat is open must show them.
#
# Run on the Android 12 emulator:
#   ADB=/usr/bin/adb ANDROID_SERIAL=emulator-5558 bash scripts/test-chat-keyboard-no-blank.sh
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

if ! command -v ffmpeg >/dev/null 2>&1; then
    echo "ffmpeg is required to inspect the keyboard-open frames" >&2
    exit 1
fi

STAMP=$(date +%s)
NUM="+1555736$(printf '%04d' $((STAMP % 10000)))"
NAME="Keyboard Test $STAMP"
MARK="keyboard probe $STAMP"
NOW_MS=$(( STAMP * 1000 ))
PREF_XML="$TMP/keyboard-blank-settings.xml"
ORIG_THEME_LINE=""
ORIG_ANIMATOR_SCALE=""
ORIG_WINDOW_SCALE=""
ORIG_TRANSITION_SCALE=""
VIDEO_LOCAL="$TMP/keyboard-blank.mp4"
FRAMES_DIR="$TMP/keyboard-blank-frames"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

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
            print(*b.groups())
            sys.exit(0)
sys.exit(1)
PY
}

set_theme_dark() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sleep 0.6
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" > "$PREF_XML" 2>/dev/null || true
    if [ ! -s "$PREF_XML" ]; then
        printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > "$PREF_XML"
    fi
    ORIG_THEME_LINE=$(grep -o '<string name="theme_mode">[^<]*</string>' "$PREF_XML" | head -1 || true)
    python3 - "$PREF_XML" <<'PY'
import re, sys
path = sys.argv[1]
s = open(path, encoding="utf-8").read()
s = re.sub(r'\s*<string name="theme_mode">[^<]*</string>', '', s)
s = s.replace("</map>", '    <string name="theme_mode">dark</string>\n</map>')
open(path, "w", encoding="utf-8").write(s)
PY
    adb_ shell "run-as $PKG sh -c 'mkdir -p shared_prefs'"
    adb_ shell "run-as $PKG sh -c 'cat > shared_prefs/messages_settings.xml'" < "$PREF_XML"
}

restore_theme() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sleep 0.5
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" > "$PREF_XML" 2>/dev/null || true
    [ -s "$PREF_XML" ] || return 0
    python3 - "$PREF_XML" "$ORIG_THEME_LINE" <<'PY'
import re, sys
path, orig = sys.argv[1], sys.argv[2]
s = open(path, encoding="utf-8").read()
s = re.sub(r'\s*<string name="theme_mode">[^<]*</string>', '', s)
if orig:
    s = s.replace("</map>", "    " + orig + "\n</map>")
open(path, "w", encoding="utf-8").write(s)
PY
    adb_ shell "run-as $PKG sh -c 'cat > shared_prefs/messages_settings.xml'" < "$PREF_XML"
}

set_animations_on() {
    ORIG_ANIMATOR_SCALE=$(adb_ shell settings get global animator_duration_scale 2>/dev/null | tr -d '\r')
    ORIG_WINDOW_SCALE=$(adb_ shell settings get global window_animation_scale 2>/dev/null | tr -d '\r')
    ORIG_TRANSITION_SCALE=$(adb_ shell settings get global transition_animation_scale 2>/dev/null | tr -d '\r')
    adb_ shell settings put global animator_duration_scale 1 >/dev/null 2>&1
    adb_ shell settings put global window_animation_scale 1 >/dev/null 2>&1
    adb_ shell settings put global transition_animation_scale 1 >/dev/null 2>&1
}

restore_animations() {
    [ -n "$ORIG_ANIMATOR_SCALE" ] && adb_ shell settings put global animator_duration_scale "$ORIG_ANIMATOR_SCALE" >/dev/null 2>&1
    [ -n "$ORIG_WINDOW_SCALE" ] && adb_ shell settings put global window_animation_scale "$ORIG_WINDOW_SCALE" >/dev/null 2>&1
    [ -n "$ORIG_TRANSITION_SCALE" ] && adb_ shell settings put global transition_animation_scale "$ORIG_TRANSITION_SCALE" >/dev/null 2>&1
}

purge() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');\"" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');\"" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"DELETE FROM conversations WHERE address='$NUM';\"" >/dev/null 2>&1 || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    purge
    restore_theme >/dev/null 2>&1 || true
    restore_animations >/dev/null 2>&1 || true
    adb_ shell rm -f /sdcard/keyboard-blank.mp4 >/dev/null 2>&1 || true
    rm -rf "$FRAMES_DIR" "$VIDEO_LOCAL" "$PREF_XML" 2>/dev/null || true
}
trap cleanup EXIT

for p in READ_SMS SEND_SMS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done

info "Seed a short chat and force the dark theme for bubble contrast"
set_animations_on
set_theme_dark
purge
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM','$NAME','$MARK 5',$NOW_MS,0,1,'');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
if [ -z "$CID" ]; then
    bad "could not seed the conversation"
    exit 1
fi
for i in 1 2 3 4 5; do
    IS_ME=0; STATUS=received
    if [ $((i % 2)) -eq 0 ]; then IS_ME=1; STATUS=sent; fi
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$MARK $i',$((NOW_MS - (6 - i) * 60000)),$IS_ME,'$STATUS','sms',-1,'$NUM');" >/dev/null
done
COUNT=$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id=$CID;")
if [ "$COUNT" = "5" ]; then
    ok "seeded a 5-message chat (alternating outgoing blue bubbles)"
else
    bad "seed expected 5 messages, found ${COUNT:-0}"
    exit 1
fi

info "Open the chat, start recording, and open the real keyboard"
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
if wait_for_text "$MARK 5" 15; then
    ok "chat opened showing the newest message"
else
    bad "chat did not open on the seeded thread"
    exit 1
fi
sleep 1
BEFORE_EDIT=$(edit_bounds 2>/dev/null || true)
if [ -z "$BEFORE_EDIT" ]; then
    bad "could not locate the composer field before opening the keyboard"
    exit 1
fi
set -- $BEFORE_EDIT
COMPOSER_X=$(( ($1 + $3) / 2 ))
COMPOSER_Y=$(( ($2 + $4) / 2 ))

SIZE=$(adb_ shell wm size 2>/dev/null | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1)
SCREEN_W=${SIZE%x*}; SCREEN_H=${SIZE#*x}
REC_W=$(( SCREEN_W / 2 )); REC_H=$(( SCREEN_H / 2 ))

adb_ shell screenrecord --time-limit 4 --size "${REC_W}x${REC_H}" /sdcard/keyboard-blank.mp4 >/dev/null 2>&1 &
REC_PID=$!
sleep 0.6
adb_ shell input tap "$COMPOSER_X" "$COMPOSER_Y" >/dev/null 2>&1
wait "$REC_PID" || true

AFTER_EDIT=$(edit_bounds 2>/dev/null || true)
if [ -n "$AFTER_EDIT" ]; then
    set -- $AFTER_EDIT
    AFTER_TOP=$2
else
    AFTER_TOP=99999
fi
BEFORE_TOP=$(awk '{print $2}' <<< "$BEFORE_EDIT")
if [ $((BEFORE_TOP - AFTER_TOP)) -gt 200 ]; then
    ok "keyboard opened and raised the composer (${BEFORE_TOP}px -> ${AFTER_TOP}px)"
else
    bad "keyboard did not open (composer top ${BEFORE_TOP}px -> ${AFTER_TOP}px)"
fi

adb_ pull /sdcard/keyboard-blank.mp4 "$VIDEO_LOCAL" >/dev/null 2>&1 || true
if [ ! -s "$VIDEO_LOCAL" ]; then
    bad "screen recording was not produced"
    exit 1
fi
mkdir -p "$FRAMES_DIR"
ffmpeg -loglevel error -i "$VIDEO_LOCAL" -vf fps=20 "$FRAMES_DIR/f%04d.png"
FRAMES=$(ls "$FRAMES_DIR"/*.png 2>/dev/null | wc -l | tr -d ' ')
if [ "${FRAMES:-0}" -ge 10 ]; then
    ok "captured $FRAMES frames while the keyboard opened"
else
    bad "too few recorded frames (${FRAMES:-0})"
fi

info "Every frame must keep the blue outgoing bubbles visible"
RESULT=$(python3 - "$FRAMES_DIR" <<'PY'
import glob, statistics, sys
from PIL import Image
frames = sorted(glob.glob(sys.argv[1] + '/*.png'))
def blue_pixels(path):
    im = Image.open(path).convert('RGB')
    count = 0
    for r, g, b in im.getdata():
        if b > 120 and b > r * 1.5 and b > g * 1.2:
            count += 1
    return count
counts = [blue_pixels(f) for f in frames]
median = statistics.median(counts) if counts else 0
threshold = max(2000, int(median * 0.6))
bad = []
for i, n in enumerate(counts):
    # skip the first two encoder warm-up frames
    if i >= 2 and n < threshold:
        bad.append((i + 1, n))
print(len(frames), min(counts) if counts else 0, len(bad), bad[:5])
PY
)
set -- $RESULT
FRAME_COUNT=$1; MIN_BLUE=$2; BLANK_COUNT=$3; SAMPLES=${RESULT#* * * }
if [ "$BLANK_COUNT" = "0" ]; then
    ok "no blank/faded chat frames while the keyboard opened (min blue pixels=$MIN_BLUE)"
else
    bad "$BLANK_COUNT blank/faded frame(s) while the keyboard opened (min blue pixels=$MIN_BLUE; frames=$SAMPLES)"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -c "$PKG" >/dev/null 2>&1; then
    bad "app crashed while opening the keyboard"
else
    ok "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
