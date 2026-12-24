#!/usr/bin/env bash
# Compose Material 3 1.5.0 / Compose 1.13 upgrade smoke test.
#
# The theme now runs on MaterialExpressiveTheme with the expressive motion
# scheme, falling back to the standard scheme when "Reduce motion" is on. That
# decision has no pixels the suite can read, so the theme reports it:
#
#   ThemeMotion: scheme=expressive|standard
#
# The script checks both paths through the real Accessibility screen and turns
# the Accessibility mode switch and Reduce motion back off afterwards.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

INBOX=$(res_string settings_inbox_title)
ADV=$(res_string settings_advanced_title)
ACCESS=$(res_string settings_accessibility_title)
OPTIONS=$(res_string accessibility_options_title)
REDUCE=$(res_string a11y_reduce_motion_title)
for label in "$INBOX" "$ADV" "$ACCESS" "$OPTIONS" "$REDUCE"; do
    [ -n "$label" ] || { printf 'env.sh: a required string is missing\n'; exit 1; }
done

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1

TURNED_A11Y_ON=0
scheme() { adb_ logcat -d -s ThemeMotion:D 2>/dev/null | tr -d '\r' | grep -o 'scheme=[a-z]*' | tail -1; }
await_scheme() {
    local want="$1" i
    for i in $(seq 1 12); do
        [ "$(scheme)" = "scheme=$want" ] && return 0
        sleep 1
    done
    return 1
}
open_settings() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sleep 1
    adb_ shell logcat -c >/dev/null 2>&1
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
    sleep 5
    dump_ui >/dev/null 2>&1 || true
    if grep -qF 'text="Not now"' "$TMP/ui.xml" 2>/dev/null; then tap_text "Not now"; sleep 2; fi
    wait_for_text "$INBOX" 10
}
open_advanced() {
    local i
    for i in 1 2 3 4 5 6 7 8; do
        dump_ui >/dev/null 2>&1 || continue
        if tap_text "$ADV" >/dev/null 2>&1; then
            sleep 2
            wait_for_text "$ACCESS" 8 && return 0
        fi
        adb_ shell input swipe 540 1700 540 800 400 >/dev/null 2>&1
        sleep 1
    done
    return 1
}
open_accessibility() {
    dump_ui >/dev/null 2>&1 || return 1
    if ! grep -qF "text=\"$OPTIONS\"" "$TMP/ui.xml"; then
        tap_switch_near "$ACCESS" >/dev/null 2>&1 || return 1
        TURNED_A11Y_ON=1
        sleep 2
    fi
    wait_for_text "$OPTIONS" 8 || return 1
    tap_text "$OPTIONS" >/dev/null 2>&1 || return 1
    sleep 2
    wait_for_text "$REDUCE" 8
}
restore() {
    adb_ shell "am force-stop $PKG" >/dev/null 2>&1 || true
    if [ "$TURNED_A11Y_ON" = "1" ]; then
        adb_ shell "run-as $PKG sed -i 's/name=\"a11y_enabled\" value=\"true\"/name=\"a11y_enabled\" value=\"false\"/' shared_prefs/messages_settings.xml" >/dev/null 2>&1 || true
    fi
    adb_ shell "run-as $PKG sed -i 's/name=\"a11y_reduce_motion\" value=\"true\"/name=\"a11y_reduce_motion\" value=\"false\"/' shared_prefs/messages_settings.xml" >/dev/null 2>&1 || true
}
trap restore EXIT

info "Default theme uses the expressive motion scheme"
open_settings || { fail 'General settings did not open'; exit 1; }
if await_scheme expressive; then
    pass 'ThemeMotion reported scheme=expressive'
else
    fail "ThemeMotion reported '$(scheme)' instead of expressive"
fi

info "Reduce motion switches the theme to the standard scheme"
open_advanced || { fail 'Advanced settings did not open'; exit 1; }
open_accessibility || { fail 'Accessibility did not open'; exit 1; }
adb_ shell logcat -c >/dev/null 2>&1
tap_switch_near "$REDUCE" >/dev/null 2>&1 || { fail 'the Reduce motion switch is missing'; exit 1; }
if await_scheme standard; then
    pass 'ThemeMotion reported scheme=standard'
else
    fail "ThemeMotion reported '$(scheme)' instead of standard"
fi

info "Turning it back restores the expressive scheme"
adb_ shell logcat -c >/dev/null 2>&1
tap_switch_near "$REDUCE" >/dev/null 2>&1 || { fail 'the Reduce motion switch is missing on the way back'; exit 1; }
if await_scheme expressive; then
    pass 'ThemeMotion returned to scheme=expressive'
else
    fail "ThemeMotion reported '$(scheme)' after switching Reduce motion off"
fi

info "The upgraded build still draws the settings tree"
open_settings || { fail 'General settings did not reopen'; exit 1; }
if grep -qF "text=\"$INBOX\"" "$TMP/ui.xml"; then
    pass 'General settings renders on the upgraded Compose stack'
else
    fail 'General settings did not render after the upgrade'
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
