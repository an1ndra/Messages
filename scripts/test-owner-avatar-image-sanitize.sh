#!/usr/bin/env bash
# CodeQL #527/#528 regression: the owner avatar never keeps arbitrary bytes
# from a ContentResolver URI — it decodes the image and stores a bounded PNG.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

MARK="codeql527$(date +%s)$$"
PROBE_SRC="/tmp/opencode/$MARK.png"
STORED="/tmp/opencode/$MARK-stored.png"

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f files/owner/avatar files/probe-$MARK.png" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f shared_prefs/messages_owner_avatar.xml" >/dev/null 2>&1 || true
    adb_ shell "rm -f /data/local/tmp/$MARK.png" >/dev/null 2>&1 || true
    rm -f "$PROBE_SRC" "$STORED"
}
trap cleanup EXIT

info "1. Stage a 1024x1024 image inside the app's own files directory"
python3 - "$PROBE_SRC" <<'PY'
import struct, sys, zlib
w = h = 1024
row = b'\x00' + b'\x40\x80\xc0' * w
raw = row * h
def chunk(tag, data):
    body = tag + data
    return struct.pack('>I', len(data)) + body + struct.pack('>I', zlib.crc32(body) & 0xffffffff)
png = (b'\x89PNG\r\n\x1a\n'
       + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
       + chunk(b'IDAT', zlib.compress(raw))
       + chunk(b'IEND', b''))
open(sys.argv[1], 'wb').write(png)
PY
adb_ push "$PROBE_SRC" "/data/local/tmp/$MARK.png" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cat /data/local/tmp/$MARK.png > files/probe-$MARK.png'" >/dev/null 2>&1
if adb_ shell "run-as '$PKG' test -f files/probe-$MARK.png" >/dev/null 2>&1; then
    ok "1024x1024 probe file staged in app files"
else
    bad "could not stage probe file"
    exit 1
fi

info "2. Run the debug owner-avatar probe with that file URI"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es owner_avatar_probe \
    "file:///data/data/$PKG/files/probe-$MARK.png" >/dev/null 2>&1
sleep 3
SAVED=$(adb_ shell logcat -d 2>/dev/null | sed -n 's/.*OwnerAvatarProbe: saved=\(.*\)/\1/p' | tail -1 | tr -d '\r')
if [ -n "$SAVED" ] && [ "$SAVED" != "failed" ]; then
    ok "probe image was decoded and stored"
else
    bad "probe image was not stored (saved=${SAVED:-none})"
fi

info "3. Stored avatar is a PNG bounded to 512px"
adb_ exec-out run-as "$PKG" cat files/owner/avatar > "$STORED" 2>/dev/null || true
DIMS=$(python3 - "$STORED" <<'PY'
import struct, sys
try:
    data = open(sys.argv[1], 'rb').read(32)
except OSError:
    print('missing')
    raise SystemExit(0)
if len(data) < 24 or data[:8] != b'\x89PNG\r\n\x1a\n' or data[12:16] != b'IHDR':
    print('notpng')
    raise SystemExit(0)
w, h = struct.unpack('>II', data[16:24])
print(f'{w}x{h}')
PY
)
if [ "$DIMS" = "512x512" ]; then
    ok "stored avatar is re-encoded and downsampled to 512x512 PNG"
else
    bad "stored avatar is '${DIMS:-missing}' (expected 512x512 PNG)"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad "app crashed on the owner avatar probe"
else
    ok "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
