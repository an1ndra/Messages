#!/usr/bin/env bash
# Regression: the attach tray offers Video, the picker returns clips only, and
# sending one writes a video message.
#
# The clip is generated here (a 64-byte MP4 header): the point is the wiring,
# not playback — the picker lists it from MediaStore, the composer stages it and
# the send path stores media_type=video.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

MARK="vid$(date +%s)$$"
NAME="clip-$MARK.mp4"
REMOTE="/sdcard/Movies/$NAME"
VIDEO=$(res_string chat_media_video)
SEND="Send"

app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

tap_lowest_text() {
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

tap_content_desc() {
    local want="$1" c
    dump_ui >/dev/null 2>&1 || return 1
    c=$(python3 - "$TMP/ui.xml" "$want" <<'PY'
import re, sys
xml = open(sys.argv[1]).read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    d = re.search(r'content-desc="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not d or not b or d.group(1) != want:
        continue
    print((int(b.group(1)) + int(b.group(3))) // 2, (int(b.group(2)) + int(b.group(4))) // 2)
    break
PY
)
    [ -n "$c" ] || return 1
    adb_ shell input tap $c
}
MAXID=$(app_sql "SELECT IFNULL(MAX(id),0) FROM messages;")

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    app_sql "DELETE FROM messages WHERE id > ${MAXID:-0};" >/dev/null 2>&1 || true
    adb_ shell "rm -f $REMOTE" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
adb_ shell wm dismiss-keyguard >/dev/null 2>&1

info "Put a clip on the phone"
python3 - "$TMP/$NAME" <<'PY'
import struct, sys
def box(tag, payload):
    return struct.pack('>I', 8 + len(payload)) + tag + payload
data = (box(b'ftyp', b'isom' + struct.pack('>I', 0x200) + b'isommp41')
        + box(b'free', b'\x00' * 8) + box(b'mdat', b'\x00' * 16))
open(sys.argv[1], 'wb').write(data)
PY
adb_ push "$TMP/$NAME" "$REMOTE" >/dev/null
adb_ shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$REMOTE" >/dev/null 2>&1
sleep 3
COUNT=$(adb_ shell "content query --uri content://media/external/video/media --projection _display_name" 2>/dev/null | grep -c "$NAME")
[ "$COUNT" = "1" ] && pass 'the clip is indexed as a video' || { fail 'clip not indexed'; exit 1; }

info "Open a chat and the attach tray"
# A picker left open by an earlier run would sit on top of the app.
adb_ shell input keyevent 4 >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
CHAT=""
for _ in $(seq 1 8); do
    sleep 2
    dump_ui >/dev/null 2>&1 || true
    if grep -q 'content-desc="Attach"' "$TMP/ui.xml"; then CHAT=1; break; fi
    # Not in a chat: open the first conversation row.
    adb_ shell input tap 400 300 >/dev/null 2>&1
done
[ "${CHAT:-0}" = "1" ] && pass 'a chat is open' || { fail 'could not open a chat'; exit 1; }

tap_content_desc "Attach" >/dev/null || { fail 'the attach button is missing'; exit 1; }
TRAY=""
for _ in $(seq 1 6); do
    sleep 2
    dump_ui >/dev/null 2>&1 || true
    if grep -qF "text=\"$VIDEO\"" "$TMP/ui.xml"; then TRAY=1; break; fi
done
[ "${TRAY:-0}" = "1" ] && pass "the tray offers '$VIDEO'" \
    || { fail "no '$VIDEO' tile"; exit 1; }

info "Pick the clip"
tap_lowest_text "$VIDEO" || { fail "'$VIDEO' is not tappable"; exit 1; }
adb_ shell dumpsys window | grep -m1 mCurrentFocus
# The document picker builds its recents list asynchronously; wait for the row.
FOUND=""
for _ in $(seq 1 12); do
    sleep 2
    dump_ui >/dev/null 2>&1 || true
    if grep -qF "text=\"$NAME\"" "$TMP/ui.xml"; then FOUND=1; break; fi
done
[ "${FOUND:-0}" = "1" ] && pass 'the picker lists the clip' \
    || { cp "$TMP/ui.xml" /tmp/opencode/video-fail-ui.xml 2>/dev/null; fail 'the clip is not in the picker'; exit 1; }
tap_text "$NAME" >/dev/null || { fail "could not pick '$NAME'"; exit 1; }
sleep 3
dump_ui >/dev/null 2>&1 || true
grep -qF "content-desc=\"$VIDEO\"" "$TMP/ui.xml" && pass 'the composer stages a video tile' \
    || fail 'no staged video tile'

info "Send it"
tap_desc "$SEND" >/dev/null 2>&1 || tap_text "$SEND" >/dev/null 2>&1 || true
sleep 6
ROW=$(app_sql "SELECT COUNT(*) FROM messages WHERE media_type='video' AND id > ${MAXID:-0};")
[ "${ROW:-0}" = "1" ] && pass 'a video message was stored' \
    || fail "expected one video row, found ${ROW:-0}"
ME=$(app_sql "SELECT is_me FROM messages WHERE media_type='video' AND id > ${MAXID:-0} LIMIT 1;")
[ "${ME:-0}" = "1" ] && pass 'the video was stored as sent by me' \
    || fail 'the video row is not outgoing'

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
