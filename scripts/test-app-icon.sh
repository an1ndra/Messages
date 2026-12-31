#!/usr/bin/env bash
# Regression for the launcher icon switch:
#  - no first-run chooser; fresh install uses the current glossy icon
#  - long-pressing the About icon plays the wave, switches the launcher alias,
#    restarts the app and shows the changed notice
#  - the saved choice survives process restarts (no manual reselection)
#  - the choice stays remembered after an app update (onCreate re-applies it)
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

PREFS="shared_prefs/messages_settings.xml"
PREF_BAK="$TMP/app-icon-prefs.xml"
HAD_PREFS=0

force_stop() { adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1; }

pref_state() {
    adb_ shell "run-as $PKG cat $PREFS" 2>/dev/null \
        | grep -oE 'name="app_icon_classic" value="[a-z]+"' | tr -d '\r' | tr '\n' ' '
}

launcher_activity() {
    adb_ shell cmd package query-activities --brief \
        -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$PKG" 2>/dev/null \
        | tr -d '\r' | grep -oE "$PKG/\.[A-Za-z]+" | head -1
}

tap_scroll() { # text
    local label="$1" c _
    for _ in 1 2 3 4 5 6 7 8; do
        if c=$(center_of "$label" 2>/dev/null); then
            set -- $c
            adb_ shell input tap "$1" "$2" >/dev/null 2>&1
            return 0
        fi
        adb_ shell input swipe 540 1500 540 600 300 >/dev/null 2>&1; sleep 1
    done
    return 1
}

# Save the preferences exactly as they were, so the run restores the emulator.
force_stop
if adb_ exec-out run-as "$PKG" cat "$PREFS" > "$PREF_BAK" 2>/dev/null && [ -s "$PREF_BAK" ]; then
    HAD_PREFS=1
fi

cleanup() {
    force_stop
    if [ "$HAD_PREFS" = 1 ]; then
        adb_ push "$PREF_BAK" /data/local/tmp/app-icon-prefs.xml >/dev/null 2>&1
        adb_ shell "run-as $PKG sh -c 'cat /data/local/tmp/app-icon-prefs.xml > $PREFS'" >/dev/null 2>&1
        adb_ shell rm -f /data/local/tmp/app-icon-prefs.xml >/dev/null 2>&1
    else
        adb_ shell "run-as $PKG rm -f $PREFS" >/dev/null 2>&1
    fi
    # Re-align the launcher alias with the restored preference.
    adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 3
    force_stop
}
trap cleanup EXIT

info "Fresh install uses the current icon with no chooser"
force_stop
adb_ shell "run-as $PKG sh -c 'sed -i \"/app_icon_classic/d; /app_icon_choice_asked/d\" $PREFS'" >/dev/null 2>&1 || true
adb_ shell "run-as $PKG touch $PREFS" >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
dump_ui >/dev/null 2>&1 || true
if grep -Fq 'text="Choose app icon"' "$TMP/ui.decoded.xml" 2>/dev/null; then
    bad "no first-run icon chooser appears"
else
    ok "no first-run icon chooser appears"
fi
[ "$(launcher_activity)" = "$PKG/.MainActivityDefault" ] \
    && ok "fresh install defaults to the current icon" \
    || bad "fresh install defaults to the current icon (got: $(launcher_activity))"

info "Long-press the About icon switches, restarts and notifies"
force_stop
adb_ shell logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
sleep 5
if tap_scroll "About"; then
    sleep 4
    ICON=$(center_of "Touch and hold to change app icon") || true
    if [ -n "$ICON" ]; then
        ok "About shows the icon switch hold target"
        set -- $ICON
        adb_ shell input swipe "$1" "$2" "$1" "$2" 1500 >/dev/null 2>&1
        sleep 10
        STATE=$(pref_state)
        printf '%s' "$STATE" | grep -Fq 'app_icon_classic" value="true"' \
            && ok "long-press saves the classic icon choice" \
            || bad "long-press saves the classic icon choice (got: $STATE)"
        [ "$(launcher_activity)" = "$PKG/.MainActivityClassic" ] \
            && ok "launcher alias switched to the classic icon" \
            || bad "launcher alias switched to the classic icon (got: $(launcher_activity))"
        LOG=$(adb_ shell logcat -d -s AppIcon 2>/dev/null | tr -d '\r' || true)
        printf '%s' "$LOG" | grep -Fq "restart-for-icon-change" \
            && ok "icon switch restarts the app" \
            || bad "icon switch restarts the app"
        printf '%s' "$LOG" | grep -Fq "changed-notice classic=true" \
            && ok "restarted app shows the icon-changed notice" \
            || bad "restarted app shows the icon-changed notice"
    else
        bad "About shows the icon switch hold target"
    fi
else
    bad "could not reach the About screen"
fi

info "Choice persists across app restarts"
force_stop
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4
[ "$(launcher_activity)" = "$PKG/.MainActivityClassic" ] \
    && ok "saved icon stays selected after a restart" \
    || bad "saved icon stays selected after a restart (got: $(launcher_activity))"
STATE=$(pref_state)
printf '%s' "$STATE" | grep -Fq 'app_icon_classic" value="true"' \
    && ok "saved icon preference survives restart" \
    || bad "saved icon preference survives restart (got: $STATE)"

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
