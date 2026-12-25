#!/usr/bin/env bash
# Regression for issue #691: blocked numbers whose sender address is an
# alphanumeric name ("Digikala", "X1 INFO") were painted as empty rows, because
# the dialog sent every entry through formatPhoneNumber(), which strips
# non-digits from short values.
#
# Seeds an alphanumeric name, a digit-containing sender ID, and a phone number
# into blocked_numbers, opens Inbox settings -> Number blocking, and requires
# all three to be readable in the dialog. On the pre-fix build the two sender
# IDs render blank or digit-only and the text checks fail.
#
# Run: scripts/test-blocked-numbers-alphanumeric.sh
set -uo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
ok()  { echo "  [PASS] $*"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $*"; FAIL=$((FAIL + 1)); }

NAME_SENDER="Digikala"
DIGIT_SENDER="X1 INFO"
PHONE="+15550169191"
MARK="691"

dbq() {
    printf '%s' "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db" 2>/dev/null | tr -d '\r'
}

cleanup() {
    dbq "DELETE FROM blocked_numbers WHERE number IN ('$NAME_SENDER','$DIGIT_SENDER','$PHONE');" >/dev/null 2>&1
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
}
trap cleanup EXIT

screen_size() {
    adb_ shell wm size 2>/dev/null | tr -d '\r' | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p' | tail -1
}

scroll_to_row() {
    local q="$1" i w h
    read -r w h <<< "$(screen_size)"
    [ -n "$w" ] || w=1080
    [ -n "$h" ] || h=2400
    for i in $(seq 1 8); do
        layout_center "$q" >/dev/null 2>&1 && return 0
        adb_ shell input swipe "$((w / 2))" "$((h * 3 / 4))" "$((w / 2))" "$((h / 4))" 400
        sleep 1
    done
    return 1
}

info "Seed blocked senders: English name, digit-containing ID, phone"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
dbq "INSERT OR REPLACE INTO blocked_numbers(number,timestamp) VALUES('$NAME_SENDER',1700000691001); INSERT OR REPLACE INTO blocked_numbers(number,timestamp) VALUES('$DIGIT_SENDER',1700000691002); INSERT OR REPLACE INTO blocked_numbers(number,timestamp) VALUES('$PHONE',1700000691003);" >/dev/null
stored=$(dbq "SELECT COUNT(*) FROM blocked_numbers WHERE number IN ('$NAME_SENDER','$DIGIT_SENDER','$PHONE');")
[ "$stored" = "3" ] && ok "seeded 3 blocked entries" || bad "seed wrote $stored rows, expected 3"

info "Open Inbox settings -> Number blocking"
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"
sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
if tap_layout "Your profile photo" && sleep 2 && scroll_to_row "Inbox settings" && tap_layout "Inbox settings"; then
    ok "opened Inbox settings"
else
    bad "could not open Inbox settings"
fi
sleep 2
if scroll_to_row "Number blocking" && tap_layout "Number blocking"; then
    ok "opened the blocked-numbers dialog"
else
    bad "could not tap the Number blocking row"
fi
sleep 1
if wait_layout_has "Blocked numbers" 6; then
    ok "the blocked-numbers dialog is open"
else
    bad "the blocked-numbers dialog did not open"
fi

info "Alphanumeric blocked senders must keep their full names"
if wait_layout_has "$NAME_SENDER" 4; then
    ok "the English name '$NAME_SENDER' is visible"
else
    bad "the English name '$NAME_SENDER' is blank or missing"
fi
if layout_has "$DIGIT_SENDER"; then
    ok "the sender ID '$DIGIT_SENDER' is shown whole"
else
    bad "the sender ID '$DIGIT_SENDER' was stripped to digits or missing"
fi
if layout_has "9191"; then
    ok "phone numbers in the list are still shown"
else
    bad "the phone number row is missing"
fi

echo "Results: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
