#!/usr/bin/env bash
# GIF animation regression (#774):
#   - the shared Coil loader registers the native animated decoder;
#   - GIF MIME stays an image and saves as .gif;
#   - chat bubbles, preview, staged tray and the contact Media/Photos tiles all
#     use that shared Coil loader.
# On a disposable emulator it additionally seeds a real animated GIF MMS part
# and asserts Coil decoded it as an AnimatedImageDrawable in the chat bubble and
# in the contact Media / Photos browser.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.ui.GifSupportWiringTest"
GUARDED="theSharedImageLoaderRegistersAnimatedImageDecoding
gifMimeRemainsAnImageAndKeepsItsExtensionOnSave
chatBubbleAndPreviewBothUseTheSharedCoilLoader"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/gif-support-gradle.log"

info "Run GIF wiring tests"
rm -rf "$RESULTS"
(cd "$PROJECT_DIR" && ./gradlew :app:testDebugUnitTest --rerun-tasks --tests "$CLASSES") >"$LOG" 2>&1 || true
if [ ! -d "$RESULTS" ]; then
    fail "the tests produced no results (build or compile failed)"
    grep -E '^e: |error:|FAILURE:|FAILED' "$LOG" | head -20 | sed 's/^/       /'
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi
read -r TOTAL FAILURES ERRORS CASES MISSING <<<"$(
  python3 - "$RESULTS" "$(printf '%s\n' "$GUARDED" | tr '\n' ' ')" <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
results, wanted = sys.argv[1], sys.argv[2].split()
total = failures = errors = 0
cases = set()
for path in glob.glob(os.path.join(results, 'TEST-*.xml')):
    suite = ET.parse(path).getroot()
    if suite.tag != 'testsuite' or suite.get('name', '') != 'com.anindra.messages.ui.GifSupportWiringTest':
        continue
    total += int(suite.get('tests', 0))
    failures += int(suite.get('failures', 0))
    errors += int(suite.get('errors', 0))
    cases.update(c.get('name') for c in suite.iter('testcase'))
missing = [n for n in wanted if n not in cases]
print(total, failures, errors, len(cases), ' '.join(missing))
PY
)"
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL GIF wiring tests ran" || fail "no GIF wiring tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

if [[ "$ANDROID_SERIAL" != emulator-* ]]; then
    info "Runtime GIF decode skipped on $ANDROID_SERIAL (requires disposable emulator)"
    echo ""
    exit $((FAIL > 0))
fi
if ! adb_ root >/dev/null 2>&1; then
    info "Runtime GIF decode skipped (adb root unavailable)"
    echo ""
    exit $((FAIL > 0))
fi
adb_ wait-for-device
adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true

MARK="gif$(date +%s)$$"
NUM="+1555680${MARK: -4}"
STAMP=$(date +%s)
PART_NAME="gif-probe-$MARK.gif"
PART_PATH="/data/user_de/0/com.android.providers.telephony/app_parts/$PART_NAME"
P1=""; P2=""; CID=""
GIF_B64="R0lGODlhEAAQAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAFAAAACwAAAAAEAAQAAAIHQABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFgQEBACH5BAAUAAAALAAAAAAQABAAgQAA/wAAAAAAAAAAAAgdAAEIHEiwoMGDCBMqXMiwocOHECNKnEixosWBAQEAOw=="
app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
provider_sql() { adb_ shell "sqlite3 /data/data/com.android.providers.telephony/databases/mmssms.db \"$1\"" 2>/dev/null | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    app_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM'); DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
    for p in "$P1" "$P2"; do
        [ -n "$p" ] && provider_sql "DELETE FROM part WHERE _id=$p;" >/dev/null 2>&1 || true
        [ -n "$p" ] && adb_ shell "run-as '$PKG' rm -f cache/image_source/mms_part_$p" >/dev/null 2>&1 || true
    done
    adb_ shell "rm -f '$PART_PATH' /data/local/tmp/$PART_NAME" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Seed an animated GIF into the provider and the app"
for p in READ_SMS SEND_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || \
    adb_su "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1 || true
if ! app_sql "SELECT 1 FROM conversations LIMIT 1;" >/dev/null 2>&1; then
    adb_ shell am start -n "$ACT" >/dev/null 2>&1 || true
    sleep 5
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
fi
printf '%s' "$GIF_B64" | base64 -d > "$TMP/gif-probe.gif" 2>/dev/null
[ -s "$TMP/gif-probe.gif" ] || { fail "could not build the GIF fixture"; exit $((FAIL > 0)); }
adb_ shell "mkdir -p /data/user_de/0/com.android.providers.telephony/app_parts" >/dev/null 2>&1
adb_ push "$TMP/gif-probe.gif" "/data/local/tmp/$PART_NAME" >/dev/null 2>&1
adb_ shell "cp '/data/local/tmp/$PART_NAME' '$PART_PATH' && chown radio:radio '$PART_PATH' && chmod 644 '$PART_PATH'" >/dev/null 2>&1
P1=$(provider_sql "INSERT INTO part(mid,seq,ct,name,_data) VALUES(0,0,'image/gif','$PART_NAME','$PART_PATH'); SELECT last_insert_rowid();")
P2=$(provider_sql "INSERT INTO part(mid,seq,ct,name,_data) VALUES(0,1,'image/gif','$PART_NAME','$PART_PATH'); SELECT last_insert_rowid();")
if [ -n "$P1" ] && [ -n "$P2" ]; then pass "GIF MMS part rows created ($P1, $P2)"; else fail "could not create GIF part rows"; exit $((FAIL > 0)); fi
TS_MS=$((STAMP * 1000))
app_sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','gif probe',$TS_MS,0);" >/dev/null 2>&1
CID=$(app_sql "SELECT id FROM conversations WHERE address='$NUM';")
if [ -n "$CID" ]; then pass "conversation seeded ($CID)"; else fail "could not seed conversation"; exit $((FAIL > 0)); fi
app_sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES($CID,'gif media',$TS_MS,0,'received','image','content://mms/part/$P1','sms');" >/dev/null 2>&1
for i in $(seq 1 40); do
    app_sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES($CID,'filler $i',$((TS_MS + i * 1000)),1,'sent','text','','sms');" >/dev/null 2>&1
done
app_sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES($CID,'gif newest',$((TS_MS + 50000)),0,'received','image','content://mms/part/$P2','sms');" >/dev/null 2>&1

info "Chat bubble decodes the GIF as an animated drawable"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell logcat -c >/dev/null 2>&1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
ANIMATED=0
for _ in $(seq 1 15); do
    if adb_ logcat -d -s GifSupport:D 2>/dev/null | grep -q "animated=true"; then ANIMATED=1; break; fi
    sleep 1
done
[ "$ANIMATED" = 1 ] && pass "chat bubble decoded as AnimatedImageDrawable" || fail "chat bubble did not use the animated decoder"

info "Contact Media card and Photos tab show the GIF tile"
adb_ logcat -b main -c >/dev/null 2>&1 || true
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
if wait_layout_has "Media" 10 && layout_json >/dev/null 2>&1; then pass "contact details Media card opened"; else fail "contact details Media card did not open"; fi
ANIMATED=0
for _ in $(seq 1 15); do
    if adb_ logcat -d -s GifSupport:D 2>/dev/null | grep -q "animated=true"; then ANIMATED=1; break; fi
    sleep 1
done
[ "$ANIMATED" = 1 ] && pass "Media card tile decoded as AnimatedImageDrawable" || fail "Media card tile did not use the animated decoder"
tap_layout_exact "Media" >/dev/null 2>&1 || true
if wait_layout_has "Photos" 8; then pass "Media browser opened"; else fail "Media browser did not open"; fi
if layout_has "Photos" && layout_has "Video" && layout_has "Audio"; then pass "Photos tab is available"; else fail "Media tabs missing"; fi
tap_layout_exact "Photos" >/dev/null 2>&1 || true
sleep 2
if layout_json >/dev/null 2>&1 && python3 - "$TMP/layout.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
found = False
def walk(n):
    global found
    if isinstance(n, list):
        for c in n: walk(c)
    elif isinstance(n, dict):
        if n.get("off-screen"): return
        for k in ("content-desc", "contentDesc", "desc"):
            if n.get(k) == "Photo" and n.get("bounds"):
                found = True
                return
        for k in ("content", "children"):
            for c in (n.get(k) or []): walk(c)
walk(data)
sys.exit(0 if found else 1)
PY
then pass "Photos tab shows the GIF photo tile"; else fail "Photos tab has no GIF photo tile"; fi

echo ""
info "Summary: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
