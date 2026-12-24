#!/usr/bin/env bash
# Issue #613, second half: the download notice must be a notification category
# the user can switch off on its own, beside "Direct messages", "Group
# messages" and "Unknown senders" — not a channel that only exists once it has
# already annoyed them, and not one titled in developer English.
#
# Android's per-app notification settings lists every channel the app has
# created. So the assertions read the channels the platform holds:
#
#   * both download channels exist after a cold start with nothing pending, so
#     the switch is there before the first download;
#   * they are named for the user, not "mms_download" in a title;
#   * the spinner posts on one and the failure notice on the other, which is
#     what makes them separately switchable.
#
#   bash scripts/test-mms-download-channel.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

if ! adb_su id 2>/dev/null | grep -q 'uid=0'; then
    echo "ABORT: this script seeds the telephony provider and needs root (adb_su)" >&2
    exit 2
fi

PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="mmschan$(date +%s)$$"
LOCATION="http://mmsc.local/$MARKER"
PDU_ID=""

provider() { adb_su "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }

channel() {
    local id="$1" field="$2"
    adb_ shell dumpsys notification --noredact 2>/dev/null \
        | tr -d '\r' \
        | grep "NotificationChannel{mId='$id'" \
        | sed -n "s/.*$field=\([^,]*\),.*/\1/p" | head -1
}

live_on() {
    local id="$1" channel_id="$2"
    local notify_id=$(( 7100 + id % 1000 ))
    # `NotificationRecord(` is the live list: the dump also carries every
    # notification this app ever posted, so counting those would say a notice
    # was still showing long after it was replaced.
    adb_ shell dumpsys notification --noredact 2>/dev/null \
        | tr -d '\r' \
        | grep 'NotificationRecord(' \
        | grep 'pkg=com.anindra.messages' \
        | grep "id=$notify_id " \
        | grep -c "channel=$channel_id " || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ -n "$PDU_ID" ]; then
        provider "DELETE FROM part WHERE mid=$PDU_ID; DELETE FROM addr WHERE msg_id=$PDU_ID; DELETE FROM pdu WHERE _id=$PDU_ID;" >/dev/null 2>&1 || true
    fi
    adb_ shell "run-as '$PKG' rm -f shared_prefs/mms_download_budget.xml" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Both download categories exist before the first download"
# Nothing is pending, so this is only what the launch pass created.
provider "DELETE FROM pdu WHERE msg_box=1 AND m_type=130;" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4

ONGOING_NAME=$(channel "mms_download" "mName")
FAILED_NAME=$(channel "mms_download_failed" "mName")
if [ -n "$ONGOING_NAME" ]; then
    ok "the 'still downloading' category exists (name='$ONGOING_NAME')"
else
    bad "no mms_download channel: the user cannot switch the spinner off"
fi
if [ -n "$FAILED_NAME" ]; then
    ok "the 'failed' category exists (name='$FAILED_NAME')"
else
    bad "no mms_download_failed channel: a failure cannot be silenced on its own"
fi
case "$ONGOING_NAME" in
    "Message downloads"*) ok "the spinner category is titled for the user" ;;
    *mms_download*) bad "the spinner category is titled like an internal id ('$ONGOING_NAME')" ;;
    "") ;;
    *) bad "the spinner category has the wrong title ('$ONGOING_NAME')" ;;
esac
case "$FAILED_NAME" in
    "Download failures"*) ok "the failure category is titled for the user" ;;
    *mms_download*) bad "the failure category is titled like an internal id ('$FAILED_NAME')" ;;
    "") ;;
    *) bad "the failure category has the wrong title ('$FAILED_NAME')" ;;
esac

info "The spinner and the failure notice are on separate categories"
PDU_ID=$(provider "INSERT INTO pdu(thread_id,date,msg_box,m_type,read,m_size,sub_id,ct_l) VALUES(0,$(date +%s),1,130,0,0,1,'$LOCATION'); SELECT last_insert_rowid();" | tail -1)
[ -n "$PDU_ID" ] && ok "pending MMS seeded (pdu id=$PDU_ID)" || { bad "could not seed a pending MMS"; exit 1; }
adb_ shell "run-as '$PKG' rm -f shared_prefs/mms_download_budget.xml" >/dev/null 2>&1 || true

adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" \
    --ez mms_download_probe true \
    --ei mms_download_probe_row "$PDU_ID" \
    --ei mms_download_fail_next 1 \
    --ei mms_download_result 4 \
    --ei mms_download_http 504 \
    --ei mms_download_retry_ms 60000 >/dev/null 2>&1
sleep 5

if [ "$(live_on "$PDU_ID" "mms_download")" -ge 1 ]; then
    ok "a running download posts on the 'still downloading' category"
else
    bad "the spinner is not on the category the user is offered"
fi

adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell "run-as '$PKG' rm -f shared_prefs/mms_download_budget.xml" >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" \
    --ez mms_download_probe true \
    --ei mms_download_probe_row "$PDU_ID" \
    --ei mms_download_fail_next 3 \
    --ei mms_download_result 4 \
    --ei mms_download_http 504 \
    --ei mms_download_retry_ms 0 >/dev/null 2>&1
sleep 6

if [ "$(live_on "$PDU_ID" "mms_download_failed")" -ge 1 ]; then
    ok "a message the app gave up on posts on the 'failed' category"
else
    bad "the failure notice is not on its own category"
fi
if [ "$(live_on "$PDU_ID" "mms_download")" -eq 0 ]; then
    ok "the spinner is gone once the failure notice replaces it"
else
    bad "the spinner is still showing beside the failure notice"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed posting the download notices'
else
    ok 'no crash posting the download notices'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
