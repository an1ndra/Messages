#!/usr/bin/env bash
# A conversation's shortcut must not carry the sender's number anywhere a
# report prints it.
#
# The shortcut's signature was the display name, the picture marker and the
# icon's hash joined with '|', and Diagnostics prints it as
#   Bubble icons: conversation_117 +94723889854|AVATAR|471ef3e7
# — a number in the report users paste into public issues, because a chat with
# no saved contact is named by the number. The signature now reads
#   AVATAR:91bdda30d6367464
# so the picture is still diagnosable and the name is not readable.
#
# The assertion reads the shortcut the platform actually holds (dumpsys
# shortcut), not the app's intent: that is what Diagnostics reports and what a
# bugreport captures.
#
# Run: scripts/test-bubble-shortcut-privacy.sh
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

RUN=$(date +%s)
MARK="probe613$RUN"
NUM="+1555777$(( (RUN % 9000) + 1000 ))"

# `run-as` reads the debug app's own database without `adb root`: restarting
# adbd mid-script raced the role grant below and left the message with Google
# Messages instead.
sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sql "DELETE FROM messages WHERE body LIKE '%$MARK%';" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

# `cmd role` needs the rooted shell on these images; a plain shell call is
# refused and the message would land in Google Messages instead.
adb_su "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1 || true

info "A message from a number with no saved contact publishes its shortcut"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 3
adb_ emu sms send "$NUM" "shortcut privacy $MARK" >/dev/null 2>&1

# The inbound broadcast is asynchronous: the row appears a second or two after
# the emulator console accepts the text.
CONVO=""
for _ in $(seq 1 20); do
    CONVO=$(sql "SELECT conversation_id FROM messages WHERE body LIKE '%$MARK%' LIMIT 1;")
    [ -n "$CONVO" ] && break
    sleep 1
done
[ -n "$CONVO" ] && ok "the message stored as conversation $CONVO" \
                || { bad "the message never reached the database"; echo; echo "  PASS=$PASS FAIL=$FAIL"; exit 1; }

SIGNATURE=""
for _ in $(seq 1 20); do
    SIGNATURE=$(adb_ shell dumpsys shortcut 2>/dev/null | tr -d '\r' \
        | grep -A20 "id=conversation_$CONVO," | grep -o "conversation_icon=[^]}]*" | head -1 | cut -d= -f2-)
    [ -n "$SIGNATURE" ] && break
    sleep 1
done
if [ -n "$SIGNATURE" ]; then
    ok "the shortcut stores its picture fingerprint"
else
    bad "the shortcut carries no fingerprint at all"
fi

info "The fingerprint names the picture, not the sender"
case "$SIGNATURE" in
    AVATAR:*|PHOTO:*) ok "the fingerprint starts with the picture marker ($SIGNATURE)" ;;
    *) bad "the fingerprint does not name the picture: '${SIGNATURE:-none}'" ;;
esac
case "$SIGNATURE" in
    *"|"*) bad "the fingerprint still joins its parts with '|': '$SIGNATURE'" ;;
    *) ok "the fingerprint is not the old name|marker|hash form" ;;
esac
DIGITS=$(printf '%s' "$NUM" | tr -cd '0-9')
case "$SIGNATURE" in
    *"$DIGITS"*) bad "the shortcut fingerprint contains the sender's number: '$SIGNATURE'" ;;
    *) ok "the fingerprint does not contain the sender's number" ;;
esac
case "$SIGNATURE" in
    AVATAR:????????????????|PHOTO:????????????????)
        ok "the fingerprint is a fixed-width digest" ;;
    *) bad "the fingerprint is not 'MARKER:<16 hex>': '${SIGNATURE:-none}'" ;;
esac

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
