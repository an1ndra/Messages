#!/usr/bin/env bash
# Issue #613: an MMS the carrier cannot serve must stop being fetched.
#
# Before the fix the attempt count lived in a map, so every launch (and every
# repeat WAP push, and every background re-check) handed the same row three more
# attempts, and each attempt re-posted the "Downloading message" notice. A
# carrier answering HTTP 504 therefore made the notice blink back on the loop
# forever, with no failure ever reported.
#
# The carrier's 504 cannot be produced on an emulator — there is no MMSC and no
# line to answer for it — so a debug probe reports the result a failing carrier
# would, for one seeded row, with the backoff shortened to zero:
#
#   --ez mms_download_probe true --ei mms_download_probe_row <pdu id>
#   --ei mms_download_fail_next 3 --ei mms_download_result 4
#   --ei mms_download_http 504 --ei mms_download_retry_ms 0
#
# What is asserted: exactly three requests, one give-up line, the download
# notice replaced by a failure notice, no fourth request after a relaunch, and
# the notice's tap re-arming exactly one more.
#
#   bash scripts/test-mms-download-giveup.sh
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

PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
MARKER="mmsgiveup$(date +%s)$$"
LOCATION="http://mmsc.local/$MARKER"
BAD_HTTP=504
# android.telephony.SmsManager.MMS_ERROR_HTTP_FAILURE
BAD_RESULT=4

provider() { adb_su "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }

# One live record per posted notice. Filtered by the row's own notification id
# (MmsDownloadNotice.idFor) as well as the channel: a notice this run never
# cancelled — the retry step posts another one — would otherwise be counted by
# the next run, and "mms_download_failed" must not pass as "mms_download".
notice_count() {
    local channel="$1" row="$2"
    local id=$(( 7100 + row % 1000 ))
    adb_ shell dumpsys notification --noredact 2>/dev/null \
        | grep 'NotificationRecord(' \
        | grep 'pkg=com.anindra.messages' \
        | grep -E "id=${id}[ ,)]" \
        | grep -Ec "channel=${channel}([^_]|$)" || true
}

# Counted by the row id, against a baseline taken after the buffer was cleared:
# a row id can be reused by the next run, and `logcat -c` can race the app's
# writer, so the absolute count alone is not trustworthy. The Content-Location
# is not usable for this since it is masked in the log (a message handle is not
# something a report should carry).
request_count() {
    adb_ logcat -d 2>/dev/null | grep -c "MMS download requested for content://mms/$PDU_ID " || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM part WHERE mid=$PDU_ID; DELETE FROM addr WHERE msg_id=$PDU_ID; DELETE FROM pdu WHERE _id=$PDU_ID;" >/dev/null 2>&1 || true
    # SQLite reuses row ids, so a budget left behind would suppress the next run's
    # seed — which is the failure mode this script exists to catch.
    adb_ shell "run-as '$PKG' rm -f shared_prefs/mms_download_budget.xml" >/dev/null 2>&1 || true
}

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Seed an announced MMS the carrier cannot serve"
PDU_ID=$(provider "BEGIN; INSERT INTO pdu(thread_id,date,msg_box,m_type,read,m_size,sub_id,ct_l) VALUES(0,$(date +%s),1,130,0,0,1,'$LOCATION'); SELECT last_insert_rowid(); COMMIT;" | tail -1)
[ -n "$PDU_ID" ] && ok "pending MMS seeded (pdu id=$PDU_ID)" || { bad "could not seed a pending MMS"; exit 1; }
trap cleanup EXIT

info "Three failed attempts must end in a report, not a fourth request"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell run-as "$PKG" rm -f shared_prefs/mms_download_budget.xml >/dev/null 2>&1 || true
adb_ logcat -c >/dev/null 2>&1 || true
BASE_REQUESTS=$(request_count)
adb_ shell am start -n "$ACT" \
    --ez mms_download_probe true \
    --ei mms_download_probe_row "$PDU_ID" \
    --ei mms_download_fail_next 3 \
    --ei mms_download_result "$BAD_RESULT" \
    --ei mms_download_http "$BAD_HTTP" \
    --ei mms_download_retry_ms 0 >/dev/null 2>&1

for _ in $(seq 1 40); do
    adb_ logcat -d 2>/dev/null | grep -q "content://mms/$PDU_ID will not be fetched again" && break
    sleep 0.5
done

if adb_ logcat -d 2>/dev/null | grep -q "content://mms/$PDU_ID will not be fetched again"; then
    ok "the download was given up on after its budget"
else
    bad "the download never gave up (budget not spent, or the give-up was not reported)"
fi

REQUESTS=$(( $(request_count) - BASE_REQUESTS ))
if [ "${REQUESTS:-0}" -eq 3 ]; then
    ok "exactly three attempts were made (count=$REQUESTS)"
else
    bad "expected 3 attempts, saw ${REQUESTS:-0} — a spent budget was not respected"
fi

sleep 2
REQUESTS_AFTER=$(( $(request_count) - BASE_REQUESTS ))
[ "${REQUESTS_AFTER:-0}" -eq "${REQUESTS:-0}" ] \
    && ok "no further attempt followed the give-up" \
    || bad "requests kept going after the give-up (${REQUESTS_AFTER:-0})"

info "Every line has to say what happened, not just which code it was"
GIVEUP_LINE=$(adb_ logcat -d 2>/dev/null | tr -d '\r' \
    | grep "content://mms/$PDU_ID will not be fetched again" | tail -1)
case "$GIVEUP_LINE" in
    *"timed out (HTTP 504)"*) ok "the give-up line names what the carrier answered" ;;
    *) bad "the give-up line does not say what went wrong: '${GIVEUP_LINE:-none}'" ;;
esac
case "$GIVEUP_LINE" in
    *"Tap the "*) ok "the give-up line says what the user can do about it" ;;
    *) bad "the give-up line leaves the user with no next step" ;;
esac
RETRY_LINE=$(adb_ logcat -d 2>/dev/null | tr -d '\r' \
    | grep "content://mms/$PDU_ID failed (code 4), retrying" | head -1)
case "$RETRY_LINE" in
    *"timed out (HTTP 504)"*) ok "a retrying line names the reason" ;;
    *) bad "a retrying line does not name the reason: '${RETRY_LINE:-none}'" ;;
esac
case "$RETRY_LINE" in
    *"Attempt 1 of 3"*) ok "a retrying line says how far the budget has gone" ;;
    *) bad "a retrying line does not say which attempt it was" ;;
esac

info "The spinner is replaced by one failure notice"
FAILED_NOTICES=$(notice_count "mms_download_failed" "$PDU_ID")
ONGOING=$(notice_count "mms_download" "$PDU_ID")
[ "${FAILED_NOTICES:-0}" -eq 1 ] \
    && ok "one 'could not download' notice is showing" \
    || bad "expected one failure notice, found ${FAILED_NOTICES:-0}"
[ "${ONGOING:-0}" -eq 0 ] \
    && ok "the 'Downloading message' notice is gone" \
    || bad "the ongoing download notice is still showing (count=${ONGOING:-0})"

info "A relaunch must not restart the loop"
BEFORE_RELAUNCH=$(( $(request_count) - BASE_REQUESTS ))
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 6
AFTER_RELAUNCH=$(( $(request_count) - BASE_REQUESTS ))
if [ "${AFTER_RELAUNCH:-0}" -eq "${BEFORE_RELAUNCH:-0}" ]; then
    ok "opening the app did not request the given-up message again"
else
    bad "a relaunch requested the given-up message $((AFTER_RELAUNCH - BEFORE_RELAUNCH)) more time(s)"
    adb_ logcat -d 2>/dev/null | grep -E "MmsDownload|MmsImport" | tail -20
fi

if adb_ logcat -d 2>/dev/null | grep -q "pending MMS given up on: 1 of"; then
    ok "the sweep reports the row as given up on"
else
    bad "the sweep did not report the row as given up on"
fi

info "Tapping the failure notice is the one thing that re-arms it"
adb_ logcat -c >/dev/null 2>&1 || true
adb_su "am broadcast -n $PKG/com.anindra.messages.sms.MmsDownloadReceiver \
    -a com.anindra.messages.MMS_DOWNLOAD_RETRY --el mms_row_id $PDU_ID" >/dev/null 2>&1
RETRIED=0
for _ in $(seq 1 20); do
    adb_ logcat -d 2>/dev/null | grep -q "content://mms/$PDU_ID retry requested by the user" \
        && { RETRIED=1; break; }
    sleep 0.5
done
if [ "$RETRIED" = "1" ]; then
    ok "the retry reached the downloader"
else
    bad "the failure notice's retry did not reach the downloader"
fi
TAPPED=$(notice_count "mms_download_failed" "$PDU_ID")
[ "${TAPPED:-0}" -eq 0 ] \
    && ok "the failure notice is cleared once the user asks again" \
    || bad "the failure notice stayed after the retry (count=${TAPPED:-0})"

if adb_ logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed handling the give-up path'
else
    ok 'give-up path handled without a crash'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
