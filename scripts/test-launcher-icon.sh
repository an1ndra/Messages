#!/usr/bin/env bash
# Regression for the restyled launcher icon.
#
# The design stays the original bubble with three message lines and tail; only
# the style changed to the Material-You reference look: periwinkle-to-deep-blue
# plate with a soft top-left glow, white-to-pale-blue bubble, and blue gradient
# lines. The themed (monochrome) layer is untouched — bubble fill with the three
# line capsules cut out.
#
# Asserts the compiled resources in the installed APK carry the gradients and
# that the adaptive icon still points at all three layers.
#
# Run: scripts/test-launcher-icon.sh
set -euo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }

[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

AAPT2="${AAPT2:-}"
for cand in \
    "$AAPT2" \
    "$HOME/android/build-tools/36.0.0/aapt2" \
    "$HOME/Android/Sdk/build-tools/36.0.0/aapt2"; do
    [[ -n "$cand" && -x "$cand" ]] && { AAPT2="$cand"; break; }
done
[[ -x "${AAPT2:-}" ]] || { printf 'aapt2 not found (set AAPT2).\n'; exit 1; }

APK=$($ADB -s "$ANDROID_SERIAL" shell pm path "$PKG" | tr -d '\r' | sed 's/^package://')
[[ -n "$APK" ]] || { printf 'App not installed.\n'; exit 1; }
APK_FILE="$TMP/base.apk"
rm -f "$APK_FILE"
if ! $ADB -s "$ANDROID_SERIAL" pull "$APK" "$APK_FILE" >/dev/null 2>&1 || [[ ! -s "$APK_FILE" ]]; then
    # apksim's adb endpoint reports pm path but cannot pull /data/app; fall
    # back to the debug APK the script host just built, after checking the
    # installed package has the same versionCode.
    LOCAL_APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
    [[ -f "$LOCAL_APK" ]] || { printf 'Could not pull installed APK and no debug build found.\n'; exit 1; }
    cp "$LOCAL_APK" "$APK_FILE"
    INSTALLED_VC=$($ADB -s "$ANDROID_SERIAL" shell dumpsys package "$PKG" 2>/dev/null \
        | grep -m1 'versionCode=' | sed -E 's/.*versionCode=([0-9]+).*/\1/')
    LOCAL_VC=$("$AAPT2" dump badging "$APK_FILE" 2>/dev/null \
        | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
    [[ -n "$INSTALLED_VC" && "$INSTALLED_VC" == "$LOCAL_VC" ]] \
        || { printf 'Installed versionCode (%s) differs from local APK (%s).\n' \
            "$INSTALLED_VC" "$LOCAL_VC"; exit 1; }
fi

tree() { "$AAPT2" dump xmltree --file "$1" "$TMP/base.apk" 2>/dev/null || true; }

BG=$(tree res/drawable/ic_launcher_background.xml)
FG=$(tree res/drawable/ic_launcher_foreground.xml)
MONO=$(tree res/drawable/ic_launcher_monochrome.xml)

# ── Adaptive icon still wires the three layers ─────────────────────────────
for xml_name in ic_launcher ic_launcher_round; do
    XML=$(tree "res/mipmap-anydpi-v26/$xml_name.xml")
    if grep -q 'E: background' <<<"$XML" && grep -q 'E: foreground' <<<"$XML" \
        && grep -q 'E: monochrome' <<<"$XML"; then
        pass "$xml_name keeps background, foreground and monochrome layers"
    else
        fail "$xml_name is missing one of its adaptive-icon layers"
    fi
done

# ── Plate: diagonal periwinkle → deep blue + radial glow ───────────────────
BG_LIN=$(tree 'res/drawable/$ic_launcher_background__0.xml')
BG_GLOW=$(tree 'res/drawable/$ic_launcher_background__1.xml')
if grep -q 'color(0x010101a5)=#ff5b7bff' <<<"$BG_LIN" \
    && grep -q 'color(0x010101a5)=#ff1b46e0' <<<"$BG_LIN" \
    && grep -q 'type(0x010101a1)=0' <<<"$BG_LIN"; then
    pass 'plate gradient is periwinkle #5B7BFF to deep blue #1B46E0'
else
    fail 'plate gradient stops are wrong'
fi
if grep -q 'color(0x010101a5)=#33ffffff' <<<"$BG_GLOW" \
    && grep -q 'color(0x010101a5)=#00ffffff' <<<"$BG_GLOW" \
    && grep -q 'type(0x010101a1)=1' <<<"$BG_GLOW"; then
    pass 'soft radial top-left glow fades to transparent'
else
    fail 'soft radial top-left glow is missing'
fi
if grep -qi '0b57d0' <<<"$BG$FG"; then
    fail 'flat old blue #0B57D0 is still present in the coloured layers'
else
    pass 'flat old blue is gone from the coloured layers'
fi

# ── Foreground: white bubble fading to pale blue, blue gradient lines ──────
FG_BUBBLE=$(tree 'res/drawable/$ic_launcher_foreground__0.xml')
FG_LINE=$(tree 'res/drawable/$ic_launcher_foreground__1.xml')
if grep -q 'M36,12C22.745,12 12,21.4 12,33' <<<"$FG"; then
    pass 'bubble keeps the original outline path'
else
    fail 'bubble outline no longer matches the original artwork'
fi
if grep -q 'color(0x010101a5)=#ffffffff' <<<"$FG_BUBBLE" \
    && grep -q 'color(0x010101a5)=#ffe6eeff' <<<"$FG_BUBBLE"; then
    pass 'bubble fill fades white to pale blue'
else
    fail 'bubble gradient stops are wrong'
fi
if grep -q 'color(0x010101a5)=#ff1a47d6' <<<"$FG_LINE" \
    && grep -q 'color(0x010101a5)=#ff3282ff' <<<"$FG_LINE"; then
    pass 'message lines use the blue gradient'
else
    fail 'message line gradient stops are wrong'
fi
if grep -q 'M24,28L48,28' <<<"$FG" \
    && grep -q 'M24,34L44,34' <<<"$FG" \
    && grep -q 'M24,40L38,40' <<<"$FG"; then
    pass 'three message lines sit on the original positions'
else
    fail 'message lines moved'
fi
if grep -q 'strokeWidth(0x01010407)=2.5' <<<"$FG"; then
    pass 'lines keep the 2.5dp rounded stroke'
else
    fail 'line stroke width changed'
fi

# ── Themed layer untouched ─────────────────────────────────────────────────
if grep -q 'fillType(0x0101051e)=1' <<<"$MONO" \
    && grep -q 'M24,26.75' <<<"$MONO" \
    && grep -q 'M24,32.75' <<<"$MONO" \
    && grep -q 'M24,38.75' <<<"$MONO"; then
    pass 'monochrome layer still cuts the three line capsules out of the bubble'
else
    fail 'monochrome layer changed'
fi
if grep -qi 'strokeColor' <<<"$MONO"; then
    fail 'monochrome layer has opaque strokes that tinting would erase'
else
    pass 'monochrome layer has no strokes'
fi

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
