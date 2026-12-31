#!/usr/bin/env bash
# Regression: relaunching after the first import must not show the skeleton.
#
# Seeds one conversation, marks the first import done, then cold-launches
# (as swiping the app away from Recents does) and checks the first UI dump:
# the saved chat must already be there, with no skeleton/loading phase.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="relaunch$(date +%s)$$"
NUM="+1555698${MARK: -4}"
BODY="relaunch test $MARK"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a conversation"
cleanup
TS=$(date +%s000)
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$BODY',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
if [ -z "$CID" ]; then
    bad "could not seed the conversation"; exit 1
fi
sql "INSERT INTO messages(conversation_id,body,timestamp,status) VALUES($CID,'$BODY',$TS,'received');" >/dev/null 2>&1
ok "seeded a conversation"

info "Launch once so the settings file exists, then mark the first import done"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 3
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
PREFS="/data/data/$PKG/shared_prefs/messages_settings.xml"
adb_ shell "sed -i 's#<boolean name=\"first_import_done\" value=\"[^\"]*\" />##; s#</map>#<boolean name=\"first_import_done\" value=\"true\" />\n</map>#' $PREFS" >/dev/null 2>&1
grep_pref=$(adb_ shell "grep -o 'first_import_done[^>]*' $PREFS" 2>/dev/null | tr -d '\r')
echo "  $grep_pref"
case "$grep_pref" in *'"true"'*) ok "first import marked done";; *) bad "could not mark first import done";; esac

info "Cold relaunch: the first dump must already show the saved chat (no skeleton)"
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -W -n "$ACT" >/dev/null 2>&1
FIRST=""
for _ in $(seq 1 5); do
    if dump_ui; then FIRST=1; break; fi
    sleep 0.3
done
if [ "$FIRST" = 1 ] && grep -q "$MARK" "$TMP/ui.xml"; then
    ok "saved chat visible on the first frame of the relaunch"
else
    bad "skeleton/blank list on the first frame of the relaunch"
fi
if grep -q 'content-desc="Loading messages"' "$TMP/ui.xml"; then
    bad "loading progress shown on a post-import relaunch"
else
    ok "no loading progress on a post-import relaunch"
fi

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
