#!/usr/bin/env bash
# Issue #676: per-conversation notification vibration patterns.
#
# Enabling a chat's Notification profile creates its channel; the in-app
# "Vibration pattern" row then lets the user pick a built-in pattern (or a
# custom even list of millisecond durations). The choice is stored in
# conversation_notifications.vibration_pattern and the channel is rebuilt under
# the matching stable id (`messages_convo_<id>_vp...`) because Android keeps a
# channel's vibration after creation.
#
# Precondition: emulator booted and the app installed.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="vib$(date +%s)$$"
NUM="+1555676${MARK: -4}"
BODY="vibration pattern $MARK"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS VIBRATE; do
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
ok "seeded conversation $NUM (id=$CID)"

live_channel_ids() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' \
        | grep "NotificationChannel{mId='messages_convo_" \
        | grep -v "mDeleted=true" \
        | grep -oE "mId='[^']+'" | tr -d "'" | sed 's/mId=//' | sort -u
}
convo_channel() { live_channel_ids | grep -E "^messages_convo_${CID}(_|$)" | head -1; }

info "Chat details: no vibration row until Notification profile is on"
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 5
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
wait_layout_has "Notification profile" 8 || true
if layout_has "Vibration pattern"; then
    bad "vibration row appeared while Notification profile is off"
else
    ok "vibration row hidden while Notification profile is off"
fi

info "Turn Notification profile on: channel and vibration row appear"
tap_switch_layout "Notification profile" >/dev/null 2>&1
CH=""
for _ in $(seq 1 10); do
    CH=$(convo_channel)
    [ -n "$CH" ] && break
    sleep 1
done
if [ "$CH" = "messages_convo_${CID}" ]; then
    ok "default channel created with the stable base id"
else
    bad "unexpected default channel id '${CH:-none}'"
fi
wait_layout_has "Vibration pattern" 8 \
    && ok "vibration row is shown once the channel exists" \
    || bad "vibration row did not appear"

info "Pick Double tap: pattern is stored and the channel id changes"
tap_layout "Vibration pattern" >/dev/null 2>&1 || true
sleep 2
if layout_has "Double tap" && layout_has "System default"; then
    ok "pattern picker lists presets"
else
    bad "pattern picker missing presets"
fi
tap_layout "Double tap" >/dev/null 2>&1 || true
sleep 1
tap_layout "Done" >/dev/null 2>&1 || true
sleep 3
STORED=$(sql "SELECT vibration_pattern FROM conversation_notifications WHERE conversation_id=$CID;")
if [ "$STORED" = "0,80,100,80" ]; then
    ok "Double tap stored in the database"
else
    bad "stored pattern was '${STORED:-none}'"
fi
CH2=$(convo_channel)
if [ "$CH2" = "messages_convo_${CID}_vpdouble" ]; then
    ok "channel moved to messages_convo_${CID}_vpdouble"
else
    bad "channel after Double tap was '${CH2:-none}'"
fi
if layout_has "Double tap" && ! layout_has "System default"; then
    ok "row now shows Double tap"
else
    bad "row did not update to Double tap"
fi

info "Pattern survives a relaunch and re-enabling the channel"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" --es open_conversation_address "$NUM" >/dev/null 2>&1
sleep 5
tap_layout "More options" >/dev/null 2>&1 || true
sleep 1
tap_layout_exact "Details" >/dev/null 2>&1 || true
wait_layout_has "Vibration pattern" 8 || true
if layout_has "Double tap"; then
    ok "stored pattern survives a relaunch"
else
    bad "stored pattern did not survive a relaunch"
fi
tap_switch_layout "Notification profile" >/dev/null 2>&1
sleep 2
tap_switch_layout "Notification profile" >/dev/null 2>&1
sleep 3
CH3=$(convo_channel)
if [ "$CH3" = "messages_convo_${CID}_vpdouble" ]; then
    ok "re-enabling creates the channel with the stored pattern id"
else
    bad "re-enabled channel was '${CH3:-none}'"
fi

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
