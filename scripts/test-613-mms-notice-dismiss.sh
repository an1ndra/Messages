#!/usr/bin/env bash
# Issue #613: a failure notice the user swiped away must stay away.
#
# The message itself cannot be fetched — the carrier answers 504 forever — so
# the download failure is injected by the debug probe. The bug was that a late
# or repeated carrier result ran the give-up path again and re-posted the
# notice, because nothing recorded either the give-up or the dismissal.
#
#   ANDROID_SERIAL=emulator-5558 bash scripts/test-613-mms-notice-dismiss.sh
set -uo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

failed_notice_count() {
    adb_ shell dumpsys notification --noredact 2>/dev/null \
        | grep -c 'NotificationRecord(.*pkg=com.anindra.messages.*channel=mms_download_failed' || true
}
download_requests() {
    adb_ logcat -d 2>/dev/null \
        | grep -c "MMS download requested for content://mms/$PDU_ID " || true
}
log_has() {
    adb_ logcat -d 2>/dev/null | grep -qF "$1"
}

if ! adb_su id 2>/dev/null | grep -q 'uid=0'; then
    echo "ABORT: this script seeds the telephony provider and needs root (adb_su)" >&2
    exit 2
fi
if ! adb_ shell run-as "$PKG" id >/dev/null 2>&1; then
    echo "ABORT: the debug probes need a debuggable build installed" >&2
    exit 2
fi

PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="mms613_$(date +%s)_$$"
LOCATION="http://10.255.255.1/$MARKER"
provider() { adb_su "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM part WHERE mid IN (SELECT _id FROM pdu WHERE tr_id='$MARKER'); DELETE FROM addr WHERE msg_id IN (SELECT _id FROM pdu WHERE tr_id='$MARKER'); DELETE FROM pdu WHERE tr_id='$MARKER';" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed an announced MMS the carrier will never serve"
provider "INSERT INTO pdu(thread_id,date,msg_box,m_type,read,m_size,sub_id,ct_l,tr_id) VALUES(0,$(date +%s),1,130,0,0,1,'$LOCATION','$MARKER');" >/dev/null
PDU_ID=$(provider "SELECT _id FROM pdu WHERE tr_id='$MARKER';")
[ -n "$PDU_ID" ] && ok "pending MMS seeded (pdu id=$PDU_ID)" || { bad "could not seed a pending MMS"; exit 1; }

info "Three injected 504s end in one failure notice"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" \
    --ez mms_download_probe true \
    --ei mms_download_probe_row "$PDU_ID" \
    --ei mms_download_fail_next 3 \
    --ei mms_download_result 4 \
    --ei mms_download_http 504 \
    --ei mms_download_retry_ms 300 >/dev/null 2>&1

for _ in $(seq 1 60); do
    [ "$(failed_notice_count)" -gt 0 ] && break
    sleep 0.5
done
if [ "$(failed_notice_count)" -gt 0 ]; then
    ok "the give-up notice is shown once"
else
    bad "no give-up notice after three failed attempts"
fi

info "Reopening the app does not bring the notice back"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 5
if [ "$(failed_notice_count)" = "0" ]; then
    ok "a spent row does not re-post its notice on launch"
else
    bad "the notice came back on launch"
fi
if [ "$(download_requests)" = "0" ]; then
    ok "a spent row is not requested again on launch"
else
    bad "a spent row was requested $(download_requests) more time(s) on launch"
fi

info "A completion that lands after the swipe is ignored"
# The swipe delivers ACTION_DISMISS through the notice's delete intent.
adb_su "am broadcast -n $PKG/com.anindra.messages.sms.MmsDownloadReceiver \
    -a com.anindra.messages.MMS_DOWNLOAD_DISMISS --el mms_row_id $PDU_ID" >/dev/null 2>&1
if log_has "the failure notice was dismissed"; then
    ok "the swipe is recorded"
else
    bad "the swipe is not recorded (the app cannot know the notice was dismissed)"
fi

# The platform can deliver a result for an earlier attempt after the give-up.
adb_ shell am start -n "$ACT" \
    --ei mms_recheck_probe 4 \
    --ei mms_recheck_probe_row "$PDU_ID" >/dev/null 2>&1
sleep 3
if [ "$(failed_notice_count)" = "0" ]; then
    ok "a late completion does not re-post the dismissed notice"
else
    bad "a late completion brought the dismissed notice back"
fi

info "Tapping the notice still retries"
adb_ logcat -c >/dev/null 2>&1 || true
adb_su "am broadcast -n $PKG/com.anindra.messages.sms.MmsDownloadReceiver \
    -a com.anindra.messages.MMS_DOWNLOAD_RETRY --el mms_row_id $PDU_ID" >/dev/null 2>&1
for _ in $(seq 1 20); do
    [ "$(download_requests)" -gt 0 ] && break
    sleep 0.5
done
if [ "$(download_requests)" -gt 0 ]; then
    ok "a tap on the notice requests the message again"
else
    bad "a tap on the notice no longer retries"
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
