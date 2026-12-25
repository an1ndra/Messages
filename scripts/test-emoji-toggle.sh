#!/usr/bin/env bash
# Regression for the Inbox settings > "Emoji button" switch, exercised on a
# dual-SIM setup (debug `--ez fake_dual_sim true`). Default is OFF, so the chat
# input shows the SIM switcher but no emoji button; turning it ON adds the emoji
# button beside the SIM glyph; turning it back OFF removes it. Also checks that
# the MMS support row no longer shows its carrier-check description. Restores
# the default at the end.
source "$(dirname "$0")/env.sh"

SEED="+15551231177"
DUAL="true"
PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

pref_get() {
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" 2>/dev/null > "$TMP/prefs.xml"
    python3 - "$TMP/prefs.xml" <<'PY'
import re, sys
try:
    s = open(sys.argv[1]).read()
except OSError:
    s = ""
m = re.search(r'name="emoji_button_enabled" value="([^"]*)"', s)
print(m.group(1) if m else "")
PY
}

launch_home() {
    adb_ shell am force-stop "$PKG"; sleep 1
    if [ "$DUAL" = "true" ]; then
        adb_ shell am start -n "$ACT" --ez fake_dual_sim true >/dev/null 2>&1
    else
        adb_ shell am start -n "$ACT" >/dev/null 2>&1
    fi
    sleep 4
    wait_for_text "Start chat" 10 >/dev/null 2>&1
}
launch_settings() {
    adb_ shell am force-stop "$PKG"; sleep 1
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1; sleep 3
    dump_ui >/dev/null 2>&1 || true
    if grep -q 'text="Not now"' "$TMP/ui.xml" 2>/dev/null; then tap_text "Not now"; sleep 2; fi
}
open_inbox() {
    wait_for_text "Inbox settings" 12 || return 1
    tap_text "Inbox settings" || tap_contains "Inbox settings"
    sleep 1.5
}

# Advanced settings is the last row on the settings page, so it is usually
# below the fold; the same scroll loop the other settings scripts use.
open_advanced() {
    local i
    for i in 1 2 3 4 5 6 7 8 9 10; do
        dump_ui >/dev/null 2>&1 || continue
        if tap_text "Advanced settings" >/dev/null 2>&1; then
            sleep 2
            wait_for_text "MMS support" 8 && return 0
        fi
        adb_ shell input swipe 540 1700 540 800 400 >/dev/null 2>&1
        sleep 1
    done
    return 1
}

# Flip the "Emoji button" switch in Inbox settings to wanted true|false.
set_emoji() {
    local want="$1" i cur
    launch_settings; open_inbox
    for i in $(seq 1 12); do
        dump_ui
        grep -q 'text="Emoji button"' "$TMP/ui.xml" && break
        adb_ shell input swipe 540 1700 540 900 250; sleep 0.5
    done
    dump_ui
    if ! grep -q 'text="Emoji button"' "$TMP/ui.xml"; then
        bad "Inbox settings row 'Emoji button' not found"
        return 1
    fi
    cur=$(pref_get); [ -z "$cur" ] && cur=false
    if [ "$cur" != "$want" ]; then
        tap_switch_near "Emoji button"; sleep 0.8
    fi
    cur=$(pref_get); [ -z "$cur" ] && cur=false
    [ "$cur" = "$want" ] && ok "toggle set to $want" || bad "toggle stayed '$cur' (want $want)"
}

open_seed_chat() {
    launch_home
    adb_ emu sms send "$SEED" "emoji-toggle-seed" >/dev/null 2>&1; sleep 4
    local c i
    for i in 1 2 3 4 5 6; do
        dump_ui
        c=$(python3 - "$TMP/ui.xml" <<'PY'
import re, html, sys
x = open(sys.argv[1], encoding='utf-8', errors='replace').read()
for m in re.finditer(r'<node[^>]*content-desc="[^"]*"[^>]*>', x):
    tag = m.group(0)
    desc = html.unescape(re.search(r'content-desc="([^"]*)"', tag).group(1))
    bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not bounds or ('1177' not in desc and 'emoji-toggle-seed' not in desc):
        continue
    x1, y1, x2, y2 = map(int, bounds.groups())
    if y2 < 700:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
        if [ -n "$c" ]; then
            adb_ shell input tap $c; sleep 3
            dump_ui
            grep -q 'Switch SIM' "$TMP/ui.xml" && return 0
        fi
        adb_ shell input swipe 1060 1800 1060 900 300 >/dev/null 2>&1; sleep 1
    done
    adb_ shell input tap 540 305; sleep 3
    dump_ui
    grep -q 'Switch SIM' "$TMP/ui.xml"
}

info "Dual-SIM, setting OFF: SIM switcher shown, emoji hidden"
set_emoji false
open_seed_chat || bad "could not open seeded chat"
dump_ui
grep -q 'content-desc="Switch SIM"' "$TMP/ui.xml" \
    && ok "SIM switcher present on dual-SIM" \
    || bad "SIM switcher missing on dual-SIM"
grep -q 'content-desc="Emoji"' "$TMP/ui.xml" \
    && bad "emoji button visible while the setting is off" \
    || ok "emoji button hidden while the setting is off"

info "Dual-SIM, setting ON: SIM switcher and emoji both shown"
set_emoji true
open_seed_chat || bad "could not open seeded chat (on)"
dump_ui
grep -q 'content-desc="Switch SIM"' "$TMP/ui.xml" \
    && ok "SIM switcher still present with emoji enabled" \
    || bad "SIM switcher missing with emoji enabled"
grep -q 'content-desc="Emoji"' "$TMP/ui.xml" \
    && ok "emoji button appears when enabled" \
    || bad "emoji button missing when enabled"

info "Restore default OFF"
set_emoji false
open_seed_chat || bad "could not open seeded chat (restore)"
dump_ui
grep -q 'content-desc="Switch SIM"' "$TMP/ui.xml" \
    && ok "SIM switcher present after restore" \
    || bad "SIM switcher missing after restore"
grep -q 'content-desc="Emoji"' "$TMP/ui.xml" \
    && bad "emoji button still visible after restoring off" \
    || ok "emoji button hidden again"

info "MMS support no longer describes a carrier check"
launch_settings
if open_advanced; then
    found=0
    for i in $(seq 1 12); do
        dump_ui
        grep -q 'text="MMS support"' "$TMP/ui.xml" && { found=1; break; }
        adb_ shell input swipe 540 1700 540 900 250; sleep 0.5
    done
    if [ "$found" = 1 ]; then
        ok "the MMS support row is present"
        if grep -q 'text="Check each SIM for MMS"' "$TMP/ui.xml"; then
            bad "MMS support still shows the carrier-check description"
        else
            ok "MMS support has no carrier-check description"
        fi
    else
        bad "MMS support row not found on Advanced settings"
    fi
else
    bad "could not open Advanced settings"
fi

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
