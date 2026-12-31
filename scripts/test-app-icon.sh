#!/usr/bin/env bash
# Regression for the launcher icon picker:
#  - first launch after install/update shows the one-time icon chooser
#    (current glossy icon or the flat blue 1.0.38 icon) and saves the choice
#  - the launcher alias follows the saved choice
#  - the chooser never appears again
#  - long-pressing the icon on About switches the icon, restarts the app and
#    shows the changed notice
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
        | grep -oE 'name="app_icon_(choice_asked|classic)" value="[a-z]+"' | tr -d '\r' | tr '\n' ' '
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

wait_text() { # text, seconds
    local needle="$1" secs="${2:-10}" _
    for _ in $(seq 1 "$secs"); do
        dump_ui >/dev/null 2>&1 || { sleep 1; continue; }
        grep -Fq "text=\"$needle\"" "$TMP/ui.decoded.xml" 2>/dev/null && return 0
        sleep 1
    done
    return 1
}

wait_no_text() { # text, seconds
    local needle="$1" secs="${2:-10}" _
    for _ in $(seq 1 "$secs"); do
        dump_ui >/dev/null 2>&1 || { sleep 1; continue; }
        grep -Fq "text=\"$needle\"" "$TMP/ui.decoded.xml" 2>/dev/null || return 0
        sleep 1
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

info "Fresh-update state: no icon choice saved yet"
force_stop
adb_ shell "run-as $PKG sh -c 'sed -i \"/app_icon_choice_asked/d; /app_icon_classic/d\" $PREFS'" >/dev/null 2>&1 || true
adb_ shell "run-as $PKG touch $PREFS" >/dev/null 2>&1 || true

info "First launch shows the icon chooser"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
if wait_text "Choose app icon" 10; then
    ok "first launch shows the app icon chooser"
else
    bad "first launch shows the app icon chooser"
fi
if wait_text "Classic icon" 5; then
    ok "chooser offers the 1.0.38 classic icon"
else
    bad "chooser offers the 1.0.38 classic icon"
fi
if wait_text "Current icon" 5; then
    ok "chooser offers the current icon"
else
    bad "chooser offers the current icon"
fi

info "Pick the classic icon"
tap_text "Classic icon" >/dev/null 2>&1 || true
sleep 1
tap_text "Continue" >/dev/null 2>&1 || true
sleep 3
STATE=$(pref_state)
if printf '%s' "$STATE" | grep -Fq 'app_icon_choice_asked" value="true"' \
        && printf '%s' "$STATE" | grep -Fq 'app_icon_classic" value="true"'; then
    ok "choice is saved in preferences"
else
    bad "choice is saved in preferences (got: $STATE)"
fi
[ "$(launcher_activity)" = "$PKG/.MainActivityClassic" ] \
    && ok "launcher alias switched to the classic icon" \
    || bad "launcher alias switched to the classic icon (got: $(launcher_activity))"
wait_no_text "Choose app icon" 5 \
    && ok "chooser closes after choosing" \
    || bad "chooser closes after choosing"

info "Second launch does not ask again"
force_stop
adb_ shell am start -n "$ACT" >/dev/null 2>&1
wait_text "Messages" 8 || true
sleep 2
dump_ui >/dev/null 2>&1 || true
if grep -Fq 'text="Choose app icon"' "$TMP/ui.decoded.xml" 2>/dev/null; then
    bad "the chooser appears only once"
else
    ok "the chooser appears only once"
fi

info "Long-press the About icon switches back, restarts and notifies"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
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
        sleep 6
        STATE=$(pref_state)
        if printf '%s' "$STATE" | grep -Fq 'app_icon_classic" value="false"'; then
            ok "long-press switches to the alternate icon"
        else
            bad "long-press switches to the alternate icon (got: $STATE)"
        fi
        [ "$(launcher_activity)" = "$PKG/.MainActivityDefault" ] \
            && ok "launcher alias switched back to the current icon" \
            || bad "launcher alias switched back to the current icon (got: $(launcher_activity))"
        LOG=$(adb_ shell logcat -d -s AppIcon 2>/dev/null | tr -d '\r' || true)
        printf '%s' "$LOG" | grep -Fq "restart-for-icon-change" \
            && ok "icon switch restarts the app" \
            || bad "icon switch restarts the app"
        printf '%s' "$LOG" | grep -Fq "changed-notice classic=false" \
            && ok "restarted app shows the icon-changed notice" \
            || bad "restarted app shows the icon-changed notice"
    else
        bad "About shows the icon switch hold target"
    fi
else
    bad "could not reach the About screen"
fi

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
