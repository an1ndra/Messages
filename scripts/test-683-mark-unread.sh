#!/usr/bin/env bash
# Issue #683: a read conversation's long-press sheet offers "Mark unread",
# and an unread conversation's sheet offers "Mark read". Each flips the
# conversation's unread state in the database.
#
# Precondition: emulator booted and the app installed.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="unread$(date +%s)$$"
NUM="+1555968${MARK: -4}"
BODY="mark unread $MARK"

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS SEND_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed a read conversation"
cleanup
TS=$(date +%s000)
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$BODY',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
if [ -z "$CID" ]; then
    bad "could not seed the conversation"
    echo ""; echo "=== Results: $PASS passed, $FAIL failed ==="; exit 1
fi
sql "INSERT INTO messages(conversation_id,body,timestamp,status) VALUES($CID,'$BODY',$TS,'received');" >/dev/null 2>&1
ok "seeded read conversation $NUM"

unread_count() { sql "SELECT unread_count FROM conversations WHERE address='$NUM';"; }

long_press_row() {
    local c i
    for i in 1 2 3 4 5; do
        dump_ui >/dev/null 2>&1 || true
        c=$(center_of_contains "$BODY" || true)
        [ -n "$c" ] && break
        sleep 1
    done
    [ -n "$c" ] || return 1
    adb_ shell input swipe $c $c 800 >/dev/null 2>&1
}

info "Open the sheet on a read conversation"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -W -n "$ACT" >/dev/null 2>&1
sleep 4
if long_press_row && wait_for_text "Mark unread" 8; then
    if ui_has "Mark read"; then
        bad "a read conversation offers both Mark unread and Mark read"
    else
        ok "read conversation's sheet offers Mark unread"
    fi
else
    bad "long-press sheet did not show Mark unread"
fi

info "Tap Mark unread"
if tap_text "Mark unread" >/dev/null 2>&1; then
    sleep 2
    U=$(unread_count)
    if [ "$U" = "1" ]; then
        ok "conversation is unread after Mark unread (unread_count=1)"
    else
        bad "conversation stayed read (unread_count=${U:-?})"
    fi
else
    bad "could not tap Mark unread"
fi

info "Open the sheet on the unread conversation"
if long_press_row && wait_for_text "Mark read" 8; then
    if ui_has "Mark unread"; then
        bad "an unread conversation offers both Mark read and Mark unread"
    else
        ok "unread conversation's sheet offers Mark read"
    fi
else
    bad "long-press sheet did not show Mark read"
fi

info "Tap Mark read"
if tap_text "Mark read" >/dev/null 2>&1; then
    sleep 2
    U=$(unread_count)
    if [ "$U" = "0" ]; then
        ok "conversation is read after Mark read (unread_count=0)"
    else
        bad "conversation stayed unread (unread_count=${U:-?})"
    fi
else
    bad "could not tap Mark read"
fi

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
