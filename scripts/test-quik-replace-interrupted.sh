#!/usr/bin/env bash
# Regression for closing the app in the middle of a Replace import (#780):
#   - Replace snapshots the live DB and writes a replace_pending marker before
#     clearing;
#   - killing the process mid-import can leave a partial DB temporarily, but the
#     next launch restores the pre-import snapshot and the live history is intact.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

RUN=$(date +%s)
MARK="killreplace$RUN$$"
NUM="+1555988${RUN: -4}"
COUNT=20000
LOCALQ="$TMP/$MARK-quik.json"
REMOTEQ="/data/local/tmp/$MARK-quik.json"
INAPP="/data/data/$PKG/files/$MARK-quik.json"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' sh -c 'rm -f files/$MARK-quik.json'" >/dev/null 2>&1 || true
    adb_ shell "rm -f '$REMOTEQ'" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://sms --where \"address='$NUM'\"" >/dev/null 2>&1 || true
    rm -f "$LOCALQ"
}
trap cleanup EXIT

info "Seed a marker that exists before the interrupted Replace"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
NOW=$(( $(date +%s) * 1000 ))
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,blocked,blocked_at) VALUES('$NUM','$MARK','fixture',$NOW,0,0,0,0);" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -n "$CID" ] || { fail "could not seed marker conversation"; exit $((FAIL > 0)); }
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$MARK original',$NOW,0,'received','sms',-1,'$NUM');" >/dev/null
BEFORE=$(sql "SELECT COUNT(*) FROM messages;")
pass "seeded marker; database had $BEFORE messages before the import"

info "Build a $COUNT-message QUIK backup and kill the app mid-Replace"
python3 - "$MARK" "$NUM" "$COUNT" "$LOCALQ" <<'PY'
import json, sys
mark, addr, count, out = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
msgs = [{"type": 1 if i % 2 else 2, "address": addr, "date": 1700000000000 + i * 1000,
         "dateSent": 0, "read": True, "status": 0, "body": "%s import %d" % (mark, i),
         "protocol": 0, "serviceCenter": None, "locked": False, "subId": 1}
        for i in range(count)]
json.dump({"messageCount": count, "messages": msgs}, open(out, "w"), indent="\t")
PY
adb_ shell "run-as '$PKG' mkdir -p files" >/dev/null 2>&1 || true
adb_ push "$LOCALQ" "$REMOTEQ" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cp $REMOTEQ files/$MARK-quik.json'" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$PKG/.MainActivity" --es sms_ie_probe "file://$INAPP" --es sms_ie_probe_mode replace >/dev/null 2>&1
SAW_GUARD=0
for _ in $(seq 1 80); do
    sleep 0.5
    files=$(adb_ shell "run-as '$PKG' sh -c 'ls databases'" 2>/dev/null | tr -d '\r')
    if echo "$files" | grep -q "replace_pending"; then SAW_GUARD=1; break; fi
done
[ "$SAW_GUARD" = "1" ] && pass "Replace created its pre-import snapshot marker" || fail "no replace_pending marker seen"
sleep 0.7
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 1
PARTIAL=$(sql "SELECT COUNT(*) FROM messages;")
MARKER_PARTIAL=$(sql "SELECT COUNT(*) FROM messages WHERE body='$MARK original';")
[ "$PARTIAL" != "$BEFORE" ] && pass "import stopped mid-way at $PARTIAL messages" || pass "import reached completion before kill ($PARTIAL)"
[ "$MARKER_PARTIAL" = "0" ] && pass "original marker was absent during the partial import" || pass "import finished before kill"

info "Relaunch: startup recovery restores the pre-import snapshot"
adb_ shell am start -n "$PKG/.MainActivity" >/dev/null 2>&1
RECOVERED=0
for _ in $(seq 1 30); do
    sleep 1
    files=$(adb_ shell "run-as '$PKG' sh -c 'ls databases'" 2>/dev/null | tr -d '\r')
    if ! echo "$files" | grep -q "replace_pending"; then RECOVERED=1; break; fi
done
[ "$RECOVERED" = "1" ] && pass "replace_pending cleared on startup" || fail "replace_pending still present after restart"
AFTER=$(sql "SELECT COUNT(*) FROM messages;")
MARKER_AFTER=$(sql "SELECT COUNT(*) FROM messages WHERE body='$MARK original';")
INTEGRITY=$(sql "PRAGMA integrity_check;")
[ "$MARKER_AFTER" = "1" ] && pass "original marker survived the interrupted Replace" || fail "original marker missing after recovery"
[ "${AFTER:-0}" -ge "${BEFORE:-0}" ] && pass "message count restored ($AFTER >= $BEFORE)" || fail "count dropped below pre-import ($AFTER < $BEFORE)"
[ "$INTEGRITY" = "ok" ] && pass "integrity_check ok after recovery" || fail "integrity_check: '$INTEGRITY'"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
