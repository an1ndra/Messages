#!/usr/bin/env bash
# Issue #641: a "Downloading message" notice whose transfer never reports.
#
# The notice is cancelled by the platform's completion intent, and the platform
# does not always deliver one: a message announced with a dead Content-Location
# simply never answers. The notice then had no cancel and no deadline, so it
# stayed in the shade for good — 18 of them on the reporter's phone, none of them
# removable because the notice was ongoing.
#
# The transfer is the platform's, so the fixture is an announced (m_type=130) row
# pointed at an address that never answers: the download is accepted, and the
# result never comes.
#
#   ANDROID_SERIAL=emulator-5558 bash scripts/test-641-mms-notice-expiry.sh
set -uo pipefail
cd "$(dirname "$0")"
source ./env.sh

PASS=0
FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

if ! adb_su id 2>/dev/null | grep -q 'uid=0'; then
    echo "ABORT: this script seeds the telephony provider and needs root (adb_su)" >&2
    exit 2
fi
if ! adb_ shell run-as "$PKG" id >/dev/null 2>&1; then
    echo "ABORT: the debug probe needs a debuggable build installed" >&2
    exit 2
fi

PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="mms641_$(date +%s)_$$"
LOCATION="http://10.255.255.1/$MARKER"
provider() { adb_su "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }

# One notice per row, keyed 7100 + rowId % 1000 (MmsDownloadNotice.idFor), so the
# assertions can name this fixture's notice and ignore whatever else the AVD has.
notice_id() { echo $((7100 + $1 % 1000)); }

notice_record() {
    adb_ shell dumpsys notification --noredact 2>/dev/null \
        | grep -E "NotificationRecord\(.*pkg=com.anindra.messages .*id=$NOTICE_ID .*channel=mms_download " || true
}
spinner_count() { notice_record | wc -l | tr -d ' '; }
failed_count() {
    adb_ shell dumpsys notification --noredact 2>/dev/null \
        | grep -cE "NotificationRecord\(.*pkg=com.anindra.messages .*id=$NOTICE_ID .*channel=mms_download_failed" || true
}
requests() {
    adb_ logcat -d 2>/dev/null | grep -c "MMS download requested for content://mms/$PDU_ID " || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM part WHERE mid IN (SELECT _id FROM pdu WHERE tr_id='$MARKER'); DELETE FROM addr WHERE msg_id IN (SELECT _id FROM pdu WHERE tr_id='$MARKER'); DELETE FROM pdu WHERE tr_id='$MARKER';" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed an announced MMS whose carrier address never answers"
provider "INSERT INTO pdu(thread_id,date,msg_box,m_type,read,m_size,sub_id,ct_l,tr_id) VALUES(0,$(date +%s),1,130,0,0,1,'$LOCATION','$MARKER');" >/dev/null
PDU_ID=$(provider "SELECT _id FROM pdu WHERE tr_id='$MARKER';")
[ -n "$PDU_ID" ] && ok "pending MMS seeded (pdu id=$PDU_ID)" || { bad "could not seed a pending MMS"; exit 1; }
NOTICE_ID=$(notice_id "$PDU_ID")

info "The notice is shown while the transfer runs, and is not ongoing"
# The timeout is shortened through the debug probe: ten minutes is the real
# value, and a script cannot wait for it.
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" \
    --ez mms_download_probe true \
    --ei mms_download_probe_row "$PDU_ID" \
    --ei mms_download_notice_ms 6000 >/dev/null 2>&1

seen=0
for _ in $(seq 1 40); do
    [ "$(spinner_count)" -gt 0 ] && { seen=1; break; }
    sleep 0.25
done
if [ "$seen" = "1" ]; then
    ok "the 'Downloading message' notice is posted"
else
    bad "no download notice appeared for an unanswered transfer"
fi

FLAGS=$(notice_record | grep -oE 'flags=0x[0-9a-f]+' | head -1 | sed 's/flags=0x//')
if [ -z "$FLAGS" ]; then
    bad "could not read the notice's flags"
elif (( 16#$FLAGS & 0x2 )); then
    bad "the notice is ongoing (0x$FLAGS), so the user cannot dismiss it"
else
    ok "the notice is swipeable (flags=0x$FLAGS)"
fi

info "The notice goes away even though the transfer never reports"
gone=0
for _ in $(seq 1 60); do
    [ "$(spinner_count)" = "0" ] && { gone=1; break; }
    sleep 0.5
done
if [ "$gone" = "1" ]; then
    ok "the notice expired without a completion"
else
    bad "the notice is still standing after its timeout with no result to cancel it"
fi
if [ "$(provider "SELECT m_type FROM pdu WHERE tr_id='$MARKER';")" = "130" ]; then
    ok "the transfer really never completed, so the expiry is the notice's own deadline"
else
    bad "the fixture row changed state, so this run did not test an unanswered transfer"
fi
if adb_ logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad "the app crashed while the notice expired"
else
    ok "no crash"
fi

info "A row that used up its attempts is reported instead of spinning forever"
# retry_ms 0 means the backoff gate does not hold the next sweep back, so each
# launch records one attempt; notice_ms shortens the "is a result still coming"
# deadline to match the script. Nothing completes, which is the state #641 is.
reported=0
for attempt in $(seq 1 6); do
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    adb_ logcat -c >/dev/null 2>&1 || true
    adb_ shell am start -n "$ACT" \
        --ez mms_download_probe true \
        --ei mms_download_probe_row "$PDU_ID" \
        --ei mms_download_retry_ms 0 \
        --ei mms_download_notice_ms 1500 >/dev/null 2>&1
    sleep 3
    [ "$(failed_count)" -gt 0 ] && { reported=$attempt; break; }
done
if [ "$reported" -gt 0 ]; then
    ok "the unanswered row was given up on and reported (launch $reported)"
else
    bad "six launches and the row is still being requested with nothing said"
fi
if [ "$(spinner_count)" = "0" ]; then
    ok "no spinner is left standing for the given-up row"
else
    bad "a spinner outlived the give-up"
fi
if adb_ logcat -d 2>/dev/null | grep -q "never reported a result"; then
    ok "the reason is recorded in the trace"
else
    bad "the give-up does not say the transfer never reported"
fi

info "The report is not posted again on the next launch"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4
if [ "$(requests)" = "0" ]; then
    ok "a spent row is not requested again"
else
    bad "a spent row was requested $(requests) more time(s)"
fi
if [ "$(failed_count)" -le 1 ]; then
    ok "the failure is reported once"
else
    bad "the failure notice was posted again on launch"
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
