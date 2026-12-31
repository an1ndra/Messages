#!/usr/bin/env bash
# Issue #479, second pass: the location dialog acquires a fix instead of asking
# the user to paste a link.
#
# It opens on a fresh request, says how good the fix is, and can ask again with
# Reload. The emulator has no sky, so the fix is injected with `adb emu geo fix`
# — which is also what makes the whole path assertable: the coordinates on
# screen and the geo: link in the chat both have to carry that position.
#
#   bash scripts/test-location-attach.sh
set -uo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
skip() { echo "  [SKIP] $1"; }
info() { echo -e "\n=== $* ==="; }

LAT="12.971599"
LON="77.594566"
COORDS="$LAT, $LON"
LINK="geo:$LAT,$LON"

center_of() {
    dump_ui >/dev/null
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    if f'text="{want}"' in tag or f'content-desc="{want}"' in tag:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
}

center_of_text() {
    dump_ui >/dev/null
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
want = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    if f'text="{want}"' in tag:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
}

location_label=$(res_string chat_media_location)
cancel_label=$(res_string chat_cancel)
send_label=$(res_string chat_location_send)
reload_label=$(res_string location_reload)
locating_label=$(res_string location_locating)

tap_xy() { adb_ shell input tap ${1% *} ${1#* }; }

info "Setup: location on, permission granted"
adb_ shell settings put secure location_mode 3 >/dev/null 2>&1
adb_ shell pm grant "$PKG" android.permission.ACCESS_COARSE_LOCATION >/dev/null 2>&1
adb_ shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1

info "Seed a conversation so there is a chat to open"
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ emu sms send +15551234567 "location probe $(date +%s)" >/dev/null 2>&1
sleep 5

info "Open a chat and the attach tray"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
dump_ui >/dev/null
# A crash from an earlier run leaves its report over the list; it has to be
# dismissed before anything can be tapped.
if grep -q 'text="Crash report"' "$TMP/ui.decoded.xml" 2>/dev/null; then
    crash=$(center_of_text "Delete" || true)
    [ -n "$crash" ] && tap_xy "$crash" && sleep 2
    dump_ui >/dev/null
fi
row=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
best = None
for m in re.finditer(r'<node[^>]*content-desc="([^"]+)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
    y1 = int(m.group(3))
    if y1 > 300 and (best is None or y1 < best[0]):
        best = (y1, (int(m.group(2)) + int(m.group(4))) // 2, (int(m.group(3)) + int(m.group(5))) // 2)
if not best:
    sys.exit(1)
print(best[1], best[2])
PY
) || true
[ -n "$row" ] && tap_xy "$row" && sleep 3 || { bad "no conversation to open"; exit 1; }

attach=$(center_of "Attach" || true)
[ -n "$attach" ] && tap_xy "$attach" && sleep 2 || { bad "attach button not found"; exit 1; }
if dump_ui >/dev/null && grep -q "text=\"$location_label\"" "$TMP/ui.decoded.xml"; then
    ok "the tray offers '$location_label'"
else
    bad "the tray has no '$location_label' entry"
fi

info "The dialog asks for a fix by itself"
loc=$(center_of "$location_label" || true)
[ -n "$loc" ] && tap_xy "$loc" && sleep 1 || { bad "locator row not tappable"; exit 1; }
# The emulator answers instantly, so the "locating" wording may already be gone;
# the trace is what proves the request went out either way.
adb_ emu geo fix "$LON" "$LAT" >/dev/null 2>&1
sleep 3
if adb_ logcat -d 2>/dev/null | grep -q "LocationFix: requested"; then
    ok "opening the dialog requested a fix"
else
    bad "no fix was requested when the dialog opened"
fi

dump_ui >/dev/null
if grep -qE 'text="12\.9715[0-9]+, 77\.5945[0-9]+"' "$TMP/ui.decoded.xml"; then
    ok "the fix is shown as coordinates ($COORDS)"
else
    bad "the dialog does not show the injected fix"
fi
if grep -qE 'text="(Accurate to|Not very precise)' "$TMP/ui.decoded.xml"; then
    ok "the dialog says how accurate the fix is"
else
    bad "no accuracy line in the dialog"
fi
if [ -n "$locating_label" ] && grep -q "text=\"$locating_label\"" "$TMP/ui.decoded.xml"; then
    bad "the dialog is still 'locating' after a fix arrived"
else
    ok "the dialog left the locating state"
fi

info "Reload asks again"
BEFORE=$(adb_ logcat -d 2>/dev/null | grep -c "LocationFix: requested" || true)
reload=$(center_of "$reload_label" || true)
if [ -n "$reload" ]; then
    tap_xy "$reload"; sleep 2
    adb_ emu geo fix "$LON" "$LAT" >/dev/null 2>&1
    sleep 3
    AFTER=$(adb_ logcat -d 2>/dev/null | grep -c "LocationFix: requested" || true)
    if [ "${AFTER:-0}" -gt "${BEFORE:-0}" ]; then
        ok "Reload requested a fresh fix"
    else
        bad "Reload did not request anything"
    fi
    dump_ui >/dev/null
    grep -qE 'text="12\.9715[0-9]+, 77\.5945[0-9]+"' "$TMP/ui.decoded.xml" \
        && ok "a fix is on screen while reloading" \
        || bad "reloading blanked the dialog"
else
    bad "no reload control in the dialog"
fi

info "Send carries the fix into the chat"
for _ in $(seq 1 10); do
    dump_ui >/dev/null
    grep -qE 'text="12\.9715[0-9]+, 77\.5945[0-9]+"' "$TMP/ui.decoded.xml" && break
    sleep 1
done
send=$(center_of_text "$send_label" || true)
[ -n "$send" ] && tap_xy "$send" && sleep 3 || bad "no send button"
BODY=$(adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"SELECT body FROM messages ORDER BY id DESC LIMIT 1;\"" 2>/dev/null | tr -d '\r')
case "$BODY" in
    geo:12.9715*) ok "the sent message carries the fix ($BODY)" ;;
    geo:*) bad "a geo: link was sent but not with the fix: $BODY" ;;
    *) bad "no geo: link reached the chat (last body: '${BODY:-none}')" ;;
esac

adb_ shell am force-stop "$PKG" >/dev/null 2>&1

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
