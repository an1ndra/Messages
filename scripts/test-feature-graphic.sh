#!/usr/bin/env bash
# Regression for the F-Droid feature graphic (the banner above the app
# description in the F-Droid client).
#
# fdroidserver reads fastlane/metadata/android/en-US/images/featureGraphic.png
# from the commit of the version it builds and publishes it as-is: it does not
# resize, crop or validate it, and a file it cannot decode disappears from the
# listing with no build failure anywhere. So the checks here are about the
# contract the client expects, not about pixels looking right.
#
# This is an asset check, so it needs no device and no emulator.
#
# Run: bash scripts/test-feature-graphic.sh
source "$(dirname "$0")/env.sh"

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }

GRAPHIC="$PROJECT_DIR/fastlane/metadata/android/en-US/images/featureGraphic.png"

if [ -f "$GRAPHIC" ]; then
    pass "featureGraphic.png is in the en-US fallback folder"
else
    fail "missing $GRAPHIC (F-Droid will show no banner)"
fi

if [ -f "$GRAPHIC" ]; then
    dims=$(python3 - "$GRAPHIC" <<'PY'
import sys
d = open(sys.argv[1], 'rb').read()
if len(d) < 24 or d[:4] != b'\x89PNG':
    print('not-a-png')
else:
    print(f"{int.from_bytes(d[16:20], 'big')}x{int.from_bytes(d[20:24], 'big')}")
PY
)
    if [ "$dims" = "1024x500" ]; then
        pass "banner is a 1024x500 PNG (${dims})"
    else
        fail "banner must be a 1024x500 PNG, found ${dims}"
    fi

    bytes=$(wc -c < "$GRAPHIC" | tr -d ' ')
    if [ "$bytes" -lt 262144 ]; then
        pass "banner is ${bytes} bytes (< 256 KB)"
    else
        fail "banner is ${bytes} bytes, over the 256 KB ceiling"
    fi

    if git -C "$PROJECT_DIR" ls-files --error-unmatch \
        "fastlane/metadata/android/en-US/images/featureGraphic.png" >/dev/null 2>&1; then
        pass "banner is tracked by git, so the release commit carries it"
    else
        printf '[INFO] banner is not committed yet - it only reaches F-Droid once it is\n'
    fi
fi

printf '\n%d passed, %d failed\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
