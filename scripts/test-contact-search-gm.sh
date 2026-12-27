#!/usr/bin/env bash
# Regression: the 1:1 contact details page has a Search action that opens the
# Google Messages-style search screen — a rounded "Search conversation" field, six
# category pills in two columns (Starred, Images, Videos, Sound, Places, Links)
# and text/media search scoped to this conversation. Locked messages stay out.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="cs$(date +%s)$$"
NUM="+1555722${MARK: -4}"
TS=$(date +%s000)
PREFS="/data/data/$PKG/shared_prefs/messages_settings.xml"

adb_ root >/dev/null 2>&1 || true; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS GET_ACCOUNTS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a 1:1 conversation with text, media, link, place, starred and locked messages"
cleanup
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 4
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1

sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','alpha entry',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -z "$CID" ] && { bad "could not seed conversation"; exit 1; }
add() {
    sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,starred,locked) VALUES($CID,'$1',$((TS + $3)),0,'received','$2','',${4:-0},${5:-0});" >/dev/null 2>&1
}
add "alpha entry $MARK" "text" 10
add "starred note $MARK" "text" 20 1
add "see https://example.com/$MARK" "text" 30
add "geo:12.9716,77.5946?q=MG+Road+$MARK" "text" 40
add "locked alpha secret" "text" 50 0 1
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri) VALUES($CID,'captioned image',$((TS + 60)),0,'received','image','content://mms/part/61');" >/dev/null 2>&1
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri) VALUES($CID,'a clip',$((TS + 70)),0,'received','video','content://mms/part/70');" >/dev/null 2>&1
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri) VALUES($CID,'',$((TS + 80)),0,'received','audio','content://mms/part/80');" >/dev/null 2>&1
ok "seeded conversation $CID"

info "Open the 1:1 contact details page and tap Search"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 5
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
wait_layout_has "Media" 8 && ok "contact details opened" || bad "contact details did not open"
tap_layout_exact "Search" >/dev/null 2>&1 || true
sleep 2

if wait_layout_has "Search conversation" 6; then
    ok "1:1 search screen shows the GM-style 'Search conversation' field"
else
    bad "search field hint missing"
fi
CATS=1
for label in Starred Images Videos Sound Places Links; do
    if ! layout_has "$label"; then
        bad "search category '$label' missing"
        CATS=0
    fi
done
[ "$CATS" = "1" ] && ok "all six search category pills are shown"

info "Links category filters to messages containing links"
tap_layout_exact "Links" >/dev/null 2>&1 || true
sleep 2
if layout_has "example.com/$MARK"; then
    ok "Links shows the linked message"
else
    bad "Links did not show the linked message"
fi
if layout_has "alpha entry $MARK"; then
    bad "Links should not show a plain text message"
else
    ok "Links hides plain text messages"
fi

# Clear the category chip, then test Starred.
tap_layout_exact "Links" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Starred" >/dev/null 2>&1 || true
sleep 2
if layout_has "starred note $MARK"; then
    ok "Starred shows the starred message"
else
    bad "Starred did not show the starred message"
fi
tap_layout_exact "Starred" >/dev/null 2>&1 || true
sleep 1

info "Places category decodes geo shares into a readable place"
tap_layout_exact "Places" >/dev/null 2>&1 || true
sleep 2
if layout_has "MG Road $MARK"; then
    ok "Places shows the decoded location name"
else
    bad "Places did not show the decoded location name"
fi
tap_layout_exact "Places" >/dev/null 2>&1 || true
sleep 1

info "Typing searches messages in this conversation only"
tap_layout_exact "Search conversation" >/dev/null 2>&1 || true
sleep 1
type_text "alpha"
sleep 3
if layout_has "alpha entry $MARK"; then
    ok "text query finds the matching message"
else
    bad "text query did not find the matching message"
fi
if layout_has "locked alpha secret"; then
    bad "a locked message leaked into search results"
else
    ok "locked message is hidden from search"
fi

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
