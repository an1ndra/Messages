#!/usr/bin/env bash
# Anything the app writes for a bug report must not name the people a message
# went to or the URL that fetches one message.
#
# Two lines carried both in the clear:
#   [send]pdu size=… from=insert-address-token to=+15551230000/TYPE=PLMN …
#   [download]requested row=42 location=http://mmsc.test/mms?x=1 attempt=2
# `to` is the recipients' own numbers, and the Content-Location path names the
# message on the carrier's server — the string the #613 reporter had to redact
# by hand before pasting their Diagnostics.
#
# What is asserted here is the real composed PDU and the real download path, not
# a unit fixture: messaged numbers lose everything but the country marker and the
# last four digits, and fetch URLs keep their host and lose their path, so a
# wrongly addressed submission and a wrong MMSC are still diagnosable.
#
#   bash scripts/test-mms-report-privacy.sh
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

RUN=$(date +%s)
MARKER="privacy$RUN"
# A number whose last four digits are distinctive enough to be searched for.
ADDRESS="+1555777$(( (RUN % 9000) + 1000 ))"
LAST4="${ADDRESS: -4}"
MEDIA_URI="content://$PKG.fileprovider/camera/$MARKER.png"
LOCATION="http://mmsc.local/$MARKER"
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
SETTINGS_PREFS="shared_prefs/messages_settings.xml"

provider() { adb_su "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }
local_query() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ -n "${SIMID_BEFORE:-}" ]; then
        adb_ shell "run-as '$PKG' sed -i 's#<int name=\"sim_subscription_id\" value=\"-*[0-9]*\"#<int name=\"sim_subscription_id\" value=\"$SIMID_BEFORE\"#' $SETTINGS_PREFS" >/dev/null 2>&1 || true
    fi
    provider "DELETE FROM part WHERE mid IN (SELECT _id FROM pdu WHERE tr_id='$MARKER'); DELETE FROM addr WHERE msg_id IN (SELECT _id FROM pdu WHERE tr_id='$MARKER'); DELETE FROM pdu WHERE tr_id='$MARKER';" >/dev/null 2>&1 || true
    if [ -n "${PDU_ID:-}" ]; then
        provider "DELETE FROM part WHERE mid=$PDU_ID; DELETE FROM addr WHERE msg_id=$PDU_ID; DELETE FROM pdu WHERE _id=$PDU_ID;" >/dev/null 2>&1 || true
    fi
    local_query "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS'); DELETE FROM conversations WHERE address='$ADDRESS'; DELETE FROM participants WHERE normalized_destination='$ADDRESS';" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f cache/camera/$MARKER.png" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f shared_prefs/mms_download_budget.xml" >/dev/null 2>&1 || true
    rm -f "/tmp/$MARKER.png"
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Send an MMS to a known number and read the submission line"
python3 - "$MARKER" <<'PY'
import struct, sys, zlib
marker = sys.argv[1]
w = h = 2
raw = b''.join(b'\x00' + b'\xff\x00\x00' * w for _ in range(h))
def chunk(tag, data):
    body = tag + data
    return struct.pack('>I', len(data)) + body + struct.pack('>I', zlib.crc32(body) & 0xffffffff)
png = (b'\x89PNG\r\n\x1a\n'
       + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
       + chunk(b'IDAT', zlib.compress(raw))
       + chunk(b'IEND', b''))
open('/tmp/%s.png' % marker, 'wb').write(png)
PY
adb_ shell "run-as '$PKG' mkdir -p cache/camera"
adb_ push "/tmp/$MARKER.png" "/data/local/tmp/$MARKER.png" >/dev/null
adb_ shell "run-as '$PKG' sh -c 'cat /data/local/tmp/$MARKER.png > cache/camera/$MARKER.png'" >/dev/null

SIMID_BEFORE=$(adb_ shell "run-as '$PKG' cat $SETTINGS_PREFS" 2>/dev/null | tr -d '\r' \
    | sed -n 's/.*name="sim_subscription_id"[^>]*value="\(-*[0-9]*\)".*/\1/p' | head -1)
adb_ shell "run-as '$PKG' sed -i 's#<int name=\"sim_subscription_id\" value=\"-*[0-9]*\"#<int name=\"sim_subscription_id\" value=\"-1\"#' $SETTINGS_PREFS" >/dev/null 2>&1 || true

adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4
adb_ shell am start -n "$ACT" --es mms_probe "$MEDIA_URI" --es mms_probe_to "$ADDRESS" >/dev/null 2>&1

SEND_LINE=""
for _ in $(seq 1 30); do
    SEND_LINE=$(adb_ shell logcat -d -s MmsTrace 2>/dev/null | tr -d '\r' | grep 'send pdu ' | tail -1)
    [ -n "$SEND_LINE" ] && break
    sleep 1
done
if [ -n "$SEND_LINE" ]; then
    ok "the submission was reported"
else
    bad "no submission line in the trace"
fi
case "$SEND_LINE" in
    *"to=+***$LAST4/TYPE=PLMN"*) ok "the recipient is masked to its last four digits" ;;
    *) bad "the recipient is not masked: '$SEND_LINE'" ;;
esac
case "$SEND_LINE" in
    *"to=+***$LAST4/TYPE=PLMN"*) ok "the submission keeps the digits a wrong recipient is spotted by" ;;
    *) bad "the submission lost the recipient's last four digits" ;;
esac
case "$SEND_LINE" in
    *"${ADDRESS#+}"*) bad "the submission still carries the whole number" ;;
    *) ok "the submission does not carry the whole number" ;;
esac
case "$SEND_LINE" in
    *'from=insert-address-token'*) ok "the insert-address marker is left as it is" ;;
    *) bad "the insert-address marker was masked or replaced" ;;
esac
case "$SEND_LINE" in
    *'/cl=smil.xml/'*|*'/cl=-/'*) ok "part identifiers inside the PDU stay readable" ;;
    *) bad "the part identifiers were masked, so a broken PDU can no longer be read" ;;
esac

info "An announced MMS is fetched without printing the URL that fetches it"
PDU_ID=$(provider "INSERT INTO pdu(thread_id,date,msg_box,m_type,read,m_size,sub_id,ct_l) VALUES(0,$(date +%s),1,130,0,0,1,'$LOCATION'); SELECT last_insert_rowid();" | tail -1)
[ -n "$PDU_ID" ] && ok "announced MMS seeded (pdu id=$PDU_ID)" || { bad "could not seed a pending MMS"; exit 1; }

adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sleep 2
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 2

DOWNLOAD_LINE=""
for _ in $(seq 1 20); do
    DOWNLOAD_LINE=$(adb_ shell logcat -d -s MmsTrace 2>/dev/null | tr -d '\r' \
        | grep "download requested row=$PDU_ID " | tail -1)
    [ -n "$DOWNLOAD_LINE" ] && break
    sleep 1
done
if [ -n "$DOWNLOAD_LINE" ]; then
    ok "the download request was reported"
else
    bad "no download request line in the trace"
fi
case "$DOWNLOAD_LINE" in
    *"location=http://mmsc.local/***"*) ok "the fetch URL keeps its host and loses its path" ;;
    *) bad "the fetch URL is not masked: '$DOWNLOAD_LINE'" ;;
esac
case "$DOWNLOAD_LINE" in
    *"$MARKER"*) bad "the log still contains the message's server-side identifier" ;;
    *) ok "the log does not contain the message's server-side identifier" ;;
esac

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad 'app crashed while reporting a transfer'
else
    ok 'no crash while reporting'
fi

info "Result"
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
