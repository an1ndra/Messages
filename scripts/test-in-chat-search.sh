#!/usr/bin/env bash
# In-chat search (Search icon or overflow -> Search): opens the same
# Google Messages-style overlay as the 1:1 contact details search — rounded
# "Search conversation" pill, category grid, and message results scoped to the open
# conversation. Tapping a result returns to the chat at that message.
source "$(dirname "$0")/env.sh"

KW="koala$(date +%s)"
NUM="+15559990301"
TS=$(( $(date +%s) * 1000 ))
PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

sql() { echo "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db"; }

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1
for p in READ_SMS RECEIVE_SMS SEND_SMS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" android.permission.$p 2>/dev/null
done

cleanup() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');"
    sql "DELETE FROM conversations WHERE address='$NUM';"
}
trap cleanup EXIT

info "Seed a conversation with two keyword hits, far apart"
cleanup
sql "INSERT INTO conversations(address,name,snippet,timestamp,last_is_me) VALUES('$NUM','InChatSearch','tail',$TS,0);"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'first $KW hit',$TS,0,'received','text' FROM conversations WHERE address='$NUM';"
for i in $(seq 1 20); do
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'filler-$i',$((TS + i * 60000)),0,'received','text' FROM conversations WHERE address='$NUM';"
done
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'second $KW hit',$((TS + 21 * 60000)),0,'received','text' FROM conversations WHERE address='$NUM';"
for i in $(seq 22 30); do
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'filler-$i',$((TS + i * 60000)),0,'received','text' FROM conversations WHERE address='$NUM';"
done

info "Open the chat and start GM-style search"
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1; sleep 4
if ! tap_text "Search" >/dev/null 2>&1; then
    # Fall back to the overflow menu item if the icon is off screen.
    tap_text "More options" >/dev/null 2>&1 || true
    sleep 1
    if ! tap_text "Search" >/dev/null 2>&1; then bad "no Search control"; exit 1; fi
fi
sleep 2
dump_ui >/dev/null 2>&1
if ui_has "Search conversation"; then ok "GM-search pill opened"; else bad "search screen missing"; fi
if ui_has "Starred" && ui_has "Images" && ui_has "Videos" && ui_has "Sound" && ui_has "Places" && ui_has "Links"; then
    ok "category grid is shown in chat search"
else
    bad "category grid missing in chat search"
fi

info "Typing the keyword lists both matching messages in this chat"
type_text "$KW" >/dev/null 2>&1
sleep 3
dump_ui >/dev/null 2>&1
if ui_has "first $KW hit"; then ok "older hit is listed"; else bad "older hit missing"; fi
if ui_has "second $KW hit"; then ok "newer hit is listed"; else bad "newer hit missing"; fi

info "Tapping a result returns to the chat"
tap_text "second $KW hit" >/dev/null 2>&1 || true
sleep 2
dump_ui >/dev/null 2>&1
if ui_has "Search conversation"; then
    bad "search overlay still open after tapping a result"
else
    ok "search overlay closed"
fi
if ui_has "second $KW hit"; then ok "chat shows the tapped message"; else bad "chat did not land on the tapped message"; fi

echo ""
info "Results: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
