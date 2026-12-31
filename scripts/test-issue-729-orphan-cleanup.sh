#!/usr/bin/env bash
# Issue #729: the startup provider prune deleted conversations whose provider
# rows were gone, but left their scheduled_messages and conversation_notifications
# rows behind. This seeds a doomed provider-backed conversation and a local-only
# guard, launches the app so syncFromSystem prunes, and asserts:
#   - the doomed conversation, its message, scheduled send and notification row
#     are all gone;
#   - the local-only conversation and its dependent rows are untouched;
#   - the prune backup was written first.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { printf '  [PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
bad() { printf '  [FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }

on_apksim() {
    [ "$(adb_ shell getprop ro.droidsim 2>/dev/null | tr -d '\r')" = "1" ]
}

if on_apksim; then
    DROID_INSTANCE=$(adb_ shell getprop ro.droidsim.instance 2>/dev/null | tr -d '\r')
    HOST_DB="$HOME/.apksim/run/$DROID_INSTANCE/data/data/$PKG/databases/messages.db"
    db_exec() {
        python3 - "$HOST_DB" "$1" <<'PY'
import sqlite3, sys
con = sqlite3.connect(sys.argv[1])
try:
    con.executescript(sys.argv[2])
    con.commit()
finally:
    con.close()
PY
    }
    db_query() {
        python3 - "$HOST_DB" "$1" <<'PY'
import sqlite3, sys
con = sqlite3.connect(sys.argv[1])
try:
    rows = con.execute(sys.argv[2]).fetchall()
    for row in rows:
        print("|".join("" if v is None else str(v) for v in row))
except Exception:
    sys.exit(1)
finally:
    con.close()
PY
    }
else
    db_exec() {
        printf '%s' "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db" >/dev/null 2>&1
    }
    db_query() {
        printf '%s' "$1" | adb_ shell "run-as $PKG sqlite3 databases/messages.db" 2>/dev/null | tr -d '\r'
    }
fi

NUM=$(( (RANDOM * 32768 + RANDOM) % 10000000 ))
printf -v PAD '%07d' "$NUM"
ADDR="+1555$PAD"
GUARD_ADDR="+1666$PAD"
MARK="i729_$(date +%s)_$$"
NOW=$(( $(date +%s) * 1000 + 9 ))
DOOM_CONV=729001
DOOM_MSG=729002
DOOM_SCHED=729003
GUARD_CONV=729011
GUARD_MSG=729012
GUARD_SCHED=729013

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db_exec "DELETE FROM scheduled_messages WHERE id IN ($DOOM_SCHED,$GUARD_SCHED);
             DELETE FROM conversation_notifications WHERE conversation_id IN ($DOOM_CONV,$GUARD_CONV);
             DELETE FROM message_provider_ids WHERE message_id IN ($DOOM_MSG,$GUARD_MSG);
             DELETE FROM messages WHERE id IN ($DOOM_MSG,$GUARD_MSG);
             DELETE FROM conversation_recipients WHERE conversation_id IN ($DOOM_CONV,$GUARD_CONV);
             DELETE FROM conversations WHERE id IN ($DOOM_CONV,$GUARD_CONV);" 2>/dev/null || true
}
trap cleanup EXIT

adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
adb_ shell pm clear "$PKG" >/dev/null 2>&1 || true
for perm in SEND_SMS RECEIVE_SMS READ_SMS READ_CONTACTS READ_PHONE_STATE; do
    adb_ shell pm grant "$PKG" "android.permission.$perm" >/dev/null 2>&1 || true
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_su "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1 || true

# First launch builds the current schema.
adb_ shell am start -n "$ACT" >/dev/null 2>&1
VERSION=""
for _ in $(seq 1 40); do
    VERSION=$(db_query "PRAGMA user_version;" 2>/dev/null | head -1)
    [ -n "$VERSION" ] && [ "$VERSION" -ge 26 ] 2>/dev/null && break
    sleep 0.5
done
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
if [ -n "$VERSION" ] && [ "$VERSION" -ge 26 ] 2>/dev/null; then
    ok "fresh database is at v$VERSION before the fixture"
else
    bad "could not create a database (version '$VERSION')"
    exit 1
fi

# Doomed conversation: provider-backed message whose provider id does not exist
# anywhere, plus dependent rows. Guard conversation: local-only message
# (sys_id=0), which the prune must leave alone along with its dependents.
db_exec "
INSERT INTO conversations(id,address,name,snippet,timestamp,unread_count,last_is_me)
    VALUES($DOOM_CONV,'$ADDR','doomed $MARK','will vanish',$NOW,0,0);
INSERT INTO messages(id,conversation_id,body,timestamp,is_me,status,transport,sys_id,address)
    VALUES($DOOM_MSG,$DOOM_CONV,'provided $MARK',$NOW,0,'received','sms',987654321,'$ADDR');
INSERT INTO conversation_recipients(conversation_id,address) VALUES($DOOM_CONV,'$ADDR');
INSERT INTO scheduled_messages(id,address,body,timestamp,conversation_id,sub_id)
    VALUES($DOOM_SCHED,'$ADDR','queued $MARK',$((NOW + 3600000)),$DOOM_CONV,-1);
INSERT INTO conversation_notifications(conversation_id,notifications_enabled,sound)
    VALUES($DOOM_CONV,0,'');
INSERT INTO conversations(id,address,name,snippet,timestamp,unread_count,last_is_me)
    VALUES($GUARD_CONV,'$GUARD_ADDR','guard $MARK','keep me',$NOW,0,0);
INSERT INTO messages(id,conversation_id,body,timestamp,is_me,status,transport,sys_id,address)
    VALUES($GUARD_MSG,$GUARD_CONV,'local $MARK',$NOW,0,'received','sms',0,'$GUARD_ADDR');
INSERT INTO conversation_recipients(conversation_id,address) VALUES($GUARD_CONV,'$GUARD_ADDR');
INSERT INTO scheduled_messages(id,address,body,timestamp,conversation_id,sub_id)
    VALUES($GUARD_SCHED,'$GUARD_ADDR','queued $MARK',$((NOW + 3600000)),$GUARD_CONV,-1);
INSERT INTO conversation_notifications(conversation_id,notifications_enabled,sound)
    VALUES($GUARD_CONV,0,'');
"
if [ "$(db_query "SELECT count(*) FROM conversations WHERE id=$DOOM_CONV;" | head -1)" = "1" ] \
    && [ "$(db_query "SELECT count(*) FROM scheduled_messages WHERE id IN ($DOOM_SCHED,$GUARD_SCHED);" | head -1)" = "2" ]; then
    ok "fixture seeded with doomed + guard conversations and dependent rows"
else
    bad "fixture seeding failed"
    exit 1
fi

# Relaunch; the background startup sync prunes the missing provider message and
# should clean up its conversation and dependents in the same pass.
adb_ shell am start -n "$ACT" >/dev/null 2>&1
GONE=0
for _ in $(seq 1 60); do
    sleep 1
    if [ "$(db_query "SELECT count(*) FROM messages WHERE id=$DOOM_MSG;" 2>/dev/null | head -1)" = "0" ] \
        && [ "$(db_query "SELECT count(*) FROM conversations WHERE id=$DOOM_CONV;" 2>/dev/null | head -1)" = "0" ]; then
        GONE=1
        break
    fi
done
sleep 1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1

if [ "$GONE" = "1" ]; then
    ok "startup sync removed the conversation whose provider message was gone"
else
    bad "startup sync did not prune the doomed conversation"
fi

for spec in \
    "scheduled message:$DOOM_SCHED:SELECT id FROM scheduled_messages WHERE id=$DOOM_SCHED" \
    "notification row:$DOOM_CONV:SELECT conversation_id FROM conversation_notifications WHERE conversation_id=$DOOM_CONV"; do
    label=${spec%%:*}
    rest=${spec#*:}
    id=${rest%%:*}
    query=${rest#*:}
    if [ "$(db_query "$query;" 2>/dev/null | head -1)" = "" ]; then
        ok "orphaned $label was cleaned up"
    else
        bad "orphaned $label survived the sync prune"
    fi
done

if [ "$(db_query "SELECT body FROM messages WHERE id=$GUARD_MSG AND conversation_id=$GUARD_CONV;" | head -1)" = "local $MARK" ]; then
    ok "local-only conversation and message were untouched"
else
    bad "the guard conversation or message was lost"
fi
if [ "$(db_query "SELECT count(*) FROM scheduled_messages WHERE id=$GUARD_SCHED;" | head -1)" = "1" ] \
    && [ "$(db_query "SELECT count(*) FROM conversation_notifications WHERE conversation_id=$GUARD_CONV;" | head -1)" = "1" ]; then
    ok "guard conversation's scheduled and notification rows survived"
else
    bad "the cleanup removed dependent rows of a surviving conversation"
fi

BACKUP_COUNT=""
if on_apksim; then
    BACKUP_DIR="$HOME/.apksim/run/$DROID_INSTANCE/data/data/$PKG/files/prune-backups"
else
    BACKUP_DIR=""
fi
if [ -n "$BACKUP_DIR" ]; then
    BACKUP_COUNT=$(ls "$BACKUP_DIR"/before-prune-* 2>/dev/null | wc -l | tr -d ' ')
    [ "${BACKUP_COUNT:-0}" -ge 1 ] && ok "prune backup was written before deleting rows" \
        || bad "no prune backup was written"
fi

FKC=$(db_query "PRAGMA foreign_key_check;" | tr -d '\r')
if [ -z "$FKC" ]; then
    ok "foreign_key_check is clean"
else
    bad "foreign_key_check reported: $FKC"
fi

echo
printf '  %s passed, %s failed\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
