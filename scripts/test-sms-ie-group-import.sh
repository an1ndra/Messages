#!/usr/bin/env bash
# Regression: a group MMS thread in an sms-ie backup must come back as ONE group
# conversation with every member, not as a 1:1 thread per sender.
#
# Fixture: two MMS records on the same exporting thread id, sent by two
# different members, each addressed to the whole group. The import is driven by
# the debug-gated intent the sms-ie import script also uses.
source "$(dirname "$0")/env.sh"
set -euo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

MARK="grp$(date +%s)$$"
A="+155570${MARK: -4}"
B="+155571${MARK: -4}"
THREAD=424242
TMPZIP="$TMP/group-$MARK.zip"
REMOTE="/data/local/tmp/group-$MARK.zip"
INAPP="/data/data/$PKG/files/group-$MARK.zip"

db_sql() {
    adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r' && return 0
    adb_ shell "su -c \"sqlite3 /data/data/$PKG/databases/messages.db \\\"$1\\\"\"" 2>/dev/null | tr -d '\r' || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "run-as '$PKG' rm -f files/$(basename "$INAPP")" >/dev/null 2>&1 || true
    db_sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT conversation_id FROM messages WHERE body LIKE '%$MARK%');
            DELETE FROM messages WHERE body LIKE '%$MARK%';
            DELETE FROM conversations WHERE address IN ('$A','$B') AND id NOT IN (SELECT conversation_id FROM messages);" >/dev/null 2>&1 || true
    adb_ shell "rm -f $REMOTE" >/dev/null 2>&1 || true
    rm -f "$TMPZIP"
}
trap cleanup EXIT

adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true

info "Build a backup with one group thread (two senders, two members)"
python3 - "$A" "$B" "$THREAD" "$MARK" "$TMPZIP" <<'PY'
import json, sys, zipfile
a, b, thread, mark, out = sys.argv[1:6]

def mms(sender, other, ts, text):
    return {
        "_id": str(ts), "thread_id": str(thread), "date": str(ts),
        "msg_box": "1", "read": "1", "m_type": "132",
        "__sender_address": {"address": sender, "type": 137},
        "__recipient_addresses": [{"address": other, "type": 151}],
        "__parts": [{"ct": "text/plain", "text": text}],
    }

records = [
    mms(a, b, 1790279600000, "group from a %s" % mark),
    mms(b, a, 1790279601000, "group from b %s" % mark),
]
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('messages.ndjson', '\n'.join(json.dumps(r) for r in records))
print('built', out)
PY
[ -f "$TMPZIP" ] && pass 'group fixture built' || { fail 'fixture not created'; exit 1; }

info "Import it"
adb_ push "$TMPZIP" "$REMOTE" >/dev/null
adb_ shell "run-as '$PKG' sh -c 'cp $REMOTE files/$(basename "$INAPP")'" >/dev/null 2>&1
BEFORE=$(db_sql "SELECT COUNT(*) FROM messages WHERE body LIKE '%$MARK%';")
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" --es sms_ie_probe "file://$INAPP" >/dev/null
COUNT=""
for _ in $(seq 1 25); do
    sleep 2
    COUNT=$(db_sql "SELECT COUNT(*) FROM messages WHERE body LIKE '%$MARK%';")
    [ "${COUNT:-0}" -ge 2 ] && break
done
if [ "${COUNT:-0}" -ge 2 ]; then
    pass "both group messages imported ($COUNT)"
else
    fail "group messages missing (before=$BEFORE after=${COUNT:-?})"
    adb_ logcat -d -s SmsIeImport 2>/dev/null | tr -d '\r' | sed 's/^/    | /'
    exit 1
fi

info "They share one conversation with both members"
CONVOS=$(db_sql "SELECT COUNT(DISTINCT conversation_id) FROM messages WHERE body LIKE '%$MARK%';")
[ "$CONVOS" = "1" ] && pass 'the two senders landed in one thread' \
    || fail "expected 1 conversation, found $CONVOS"

CID=$(db_sql "SELECT conversation_id FROM messages WHERE body LIKE '%$MARK%' LIMIT 1;")
RECIPS=$(db_sql "SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=$CID;")
[ "$RECIPS" = "2" ] && pass 'the thread lists both members' \
    || fail "expected 2 recipients, found $RECIPS"

TITLE=$(db_sql "SELECT group_title FROM conversations WHERE id=$CID;")
[ -n "$TITLE" ] && pass "the group has a generated title ('$TITLE')" \
    || fail 'the group has no title'

info "Each bubble keeps its sender"
SENDERS=$(db_sql "SELECT COUNT(DISTINCT address) FROM messages WHERE body LIKE '%$MARK%';")
[ "$SENDERS" = "2" ] && pass 'the two senders are kept on their messages' \
    || fail "expected 2 sender addresses, found $SENDERS"

ONES=$(db_sql "SELECT COUNT(*) FROM conversations c WHERE c.id IN (SELECT conversation_id FROM messages WHERE body LIKE '%$MARK%') AND (SELECT COUNT(*) FROM conversation_recipients r WHERE r.conversation_id=c.id)=1;")
[ "${ONES:-0}" = "0" ] && pass 'no member got a 1:1 thread of their own' \
    || fail "$ONES 1:1 thread(s) were created for the group members"

printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
