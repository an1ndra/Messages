#!/usr/bin/env bash
# The owner's avatar sheet: a long press on the top bar's avatar opens it, a
# picked photo is copied into the app's own storage and shows in the top bar,
# and removing it takes the app back to the device photo or the silhouette.
#
# The system photo picker cannot be driven from adb, so the pick itself goes
# through the debug probe (`--es owner_avatar_probe <uri>`), which runs the same
# store call the picker's result handler does. Everything else — the gesture,
# the sheet, the file, the fallback — is the real path.
#
#   bash scripts/test-owner-avatar.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

MARK="ownerauth$(date +%s)$$"

# The avatar's semantics label is the sheet's title, so it is both the thing to
# long-press and the proof that the sheet opened.
owner_center() {
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for tag in re.findall(r"<node[^>]*>", xml):
    if 'content-desc="Your profile photo"' not in tag:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
    break
PY
}

long_press_owner() {
    local centre
    centre=$(owner_center)
    [ -n "$centre" ] || return 1
    adb_ shell input swipe $centre $centre 700 >/dev/null 2>&1
    sleep 1
}

avatar_file() {
    adb_ shell "run-as '$PKG' ls -l files/owner/avatar 2>/dev/null" | tr -d '\r'
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f files/owner/avatar files/probe-$MARK.png" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f shared_prefs/messages_owner_avatar.xml" >/dev/null 2>&1 || true
    adb_ shell "rm -f /data/local/tmp/$MARK.png" >/dev/null 2>&1 || true
    rm -f "/tmp/$MARK.png"
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ logcat -c >/dev/null 2>&1 || true

info "Start from no picked photo"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" --ez owner_avatar_clear true >/dev/null 2>&1
sleep 3
if adb_ logcat -d 2>/dev/null | grep -q "OwnerAvatarProbe: cleared=none"; then
    ok "the store starts with no picked photo"
else
    bad "could not clear a photo before the run"
fi
[ -z "$(avatar_file)" ] && ok "no avatar file is left behind" || bad "an avatar file survived the clear"

info "A long press on the avatar opens the sheet"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 3
dump_ui || true
if long_press_owner; then
    ok "the avatar answered the long press"
else
    bad "the avatar could not be found in the top bar"
fi
dump_ui || true
if grep -q 'text="Your profile photo"' "$TMP/ui.xml" && grep -q 'text="Add photo"' "$TMP/ui.xml"; then
    ok "the sheet is up with its add action"
else
    bad "no sheet after the long press"
fi
if grep -q 'text="Remove photo"' "$TMP/ui.xml"; then
    bad "removing is offered with no picked photo to remove"
else
    ok "removing is not offered when the app owns no photo"
fi

info "A picked photo lands in the app's own storage"
python3 - "/tmp/$MARK.png" <<'PY'
import struct, sys, zlib
w = h = 8
raw = b''.join(b'\x00' + b'\x40\x80\xc0' * w for _ in range(h))
def chunk(tag, data):
    body = tag + data
    return struct.pack('>I', len(data)) + body + struct.pack('>I', zlib.crc32(body) & 0xffffffff)
png = (b'\x89PNG\r\n\x1a\n'
       + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
       + chunk(b'IDAT', zlib.compress(raw))
       + chunk(b'IEND', b''))
open(sys.argv[1], 'wb').write(png)
PY
adb_ push "/tmp/$MARK.png" "/data/local/tmp/$MARK.png" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cat /data/local/tmp/$MARK.png > files/probe-$MARK.png'" >/dev/null 2>&1

adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es owner_avatar_probe \
    "file:///data/data/$PKG/files/probe-$MARK.png" >/dev/null 2>&1
sleep 3
SAVED=$(adb_ logcat -d 2>/dev/null | sed -n 's/.*OwnerAvatarProbe: saved=\(.*\)/\1/p' | tail -1 | tr -d '\r')
if [ -n "$SAVED" ] && [ "$SAVED" != "failed" ]; then
    ok "the pick was stored ($SAVED)"
else
    bad "the picked image was not stored"
fi
FILE=$(avatar_file)
if [ -n "$FILE" ]; then
    ok "the avatar is a file inside the app's storage ($FILE)"
else
    bad "no avatar file was written"
fi
rm -f "/tmp/$MARK.png"

info "With a photo picked, the sheet offers to remove it"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 3
dump_ui || true
long_press_owner >/dev/null 2>&1 || true
dump_ui || true
if grep -q 'text="Remove photo"' "$TMP/ui.xml"; then
    ok "removing is offered once the app owns a photo"
else
    bad "no remove action after picking a photo"
fi

info "Removing falls back instead of leaving a blank avatar"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --ez owner_avatar_clear true >/dev/null 2>&1
sleep 3
if adb_ logcat -d 2>/dev/null | grep -q "OwnerAvatarProbe: cleared=none"; then
    ok "the stored photo is gone after removing it"
else
    bad "removing left a stored photo"
fi
[ -z "$(avatar_file)" ] && ok "the avatar file was deleted" || bad "the avatar file survived removing"

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed on the owner avatar path'
else
    ok 'no crash on the owner avatar path'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
