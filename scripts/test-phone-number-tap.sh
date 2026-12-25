#!/usr/bin/env bash
# Regression for #702: a phone number in a received message is underlined
# and tappable, opening Call / Copy options. OTP codes keep their own
# tap-to-copy behaviour and are not treated as phone numbers.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

ADDR="+15559876002"
NUMBER="+1 212 555 0147"
OTP="482916"
TRACK="1Z999AA10123456784"
BODY="Please call $NUMBER or use code $OTP to confirm. Tracking $TRACK"
TS=$(date +%s)000

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR'); DELETE FROM conversations WHERE address='$ADDR';" >/dev/null 2>&1
}
trap cleanup EXIT

wake_device() {
    adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    adb_ shell wm dismiss-keyguard >/dev/null 2>&1
}
dump_retry() {
    local _
    for _ in 1 2 3; do dump_ui && return 0; sleep 1; done
    return 1
}
# Point inside the bubble text node at the given fractions. The bubble
# wraps to two lines, so callers sweep both axes: the proportional font
# makes a single estimated point unreliable.
tap_at() {
    python3 - "$TMP/ui.xml" "$1" "$2" "$3" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8', errors='replace').read()
needle, fx, fy = sys.argv[2], float(sys.argv[3]), float(sys.argv[4])
node = re.search(rf'text="{re.escape(needle)}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if not node: raise SystemExit(0)
x1, y1, x2, y2 = map(int, node.groups())
print(int(x1 + fx * (x2 - x1)), int(y1 + fy * (y2 - y1)))
PY
}

info "Seed one received message with a phone number and an OTP"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me) VALUES('$ADDR','$ADDR','$BODY',$TS,1,0);"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'$BODY',$TS,0,'received','text' FROM conversations WHERE address='$ADDR';"
[ "$(sql "SELECT COUNT(*) FROM messages WHERE body='$BODY';")" = "1" ] \
    && ok "fixture seeded" || bad "fixture seeded"

info "Open the conversation"
wake_device
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 6
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR" >/dev/null 2>&1; sleep 4
dump_retry
grep -Fq "$NUMBER" "$TMP/ui.xml" && ok "message with number rendered" || bad "message with number rendered"

info "Tapping the phone number opens Call / Copy options"
FOUND=0
# The number's pixel span depends on the proportional font and the bubble
# wraps to two lines, so sweep tap positions across its expected span.
for FRAC in 0.35 0.45 0.55 0.65; do
    for YFRAC in 0.25 0.75; do
        adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR" >/dev/null 2>&1; sleep 3
        dump_retry
        C=$(tap_at "$BODY" "$FRAC" "$YFRAC")
        [ -n "$C" ] || continue
        set -- $C; adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
        dump_retry
        if grep -Fq "Phone number" "$TMP/ui.xml"; then FOUND=1; break 2; fi
        adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 1
    done
done
[ "$FOUND" = 1 ] && ok "phone dialog appears on tap" || bad "phone dialog appears on tap"
if [ "$FOUND" = 1 ]; then
    grep -Fq "Call" "$TMP/ui.xml" && ok "dialog offers Call" || bad "dialog offers Call"
    grep -Fq "Copy number" "$TMP/ui.xml" && ok "dialog offers Copy number" || bad "dialog offers Copy number"
    adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 1
fi

info "Tapping the OTP still copies it instead of showing the phone dialog"
FOUND=0
for _ in 1 2 3; do
    adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR" >/dev/null 2>&1; sleep 3
    dump_retry
    C=$(tap_at "$BODY" 0.30 0.75)
    [ -n "$C" ] || continue
    set -- $C; adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
    dump_retry
    if grep -Fq "Phone number" "$TMP/ui.xml"; then FOUND=2; break; fi
    FOUND=1; break
done
[ "$FOUND" = 1 ] && ok "OTP tap does not open the phone dialog" \
                 || bad "OTP tap does not open the phone dialog"

info "Tapping the tracking number copies it instead of showing the phone dialog"
FOUND=0
for FRAC in 0.15 0.25 0.35 0.45; do
    for YFRAC in 0.85; do
        adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR" >/dev/null 2>&1; sleep 3
        dump_retry
        C=$(tap_at "$BODY" "$FRAC" "$YFRAC")
        [ -n "$C" ] || continue
        set -- $C; adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
        dump_retry
        if grep -Fq "Phone number" "$TMP/ui.xml"; then FOUND=2; break 2; fi
        FOUND=1
    done
done
[ "$FOUND" = 1 ] && ok "tracking tap does not open the phone dialog" \
                 || bad "tracking tap does not open the phone dialog"

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
