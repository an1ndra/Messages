#!/usr/bin/env bash
# A pre-v26 database must survive the v26 `conversations` rebuild.
#
# That migration drops UNIQUE(address) by recreating the table. The old code
# renamed the table first, which makes SQLite rewrite the children's
# REFERENCES clauses onto the renamed copy; dropping the copy with foreign
# keys enabled then cascaded through messages, conversation_notifications and
# conversation_recipients and wiped them.
#
# This script builds a v25 database with seeded rows in every child table,
# launches the app so onUpgrade runs, and asserts the rows are still there,
# the rebuilt table no longer has the constraint, and foreign_key_check is
# clean.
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
MARK="migfk_$(date +%s)_$$"
NOW=$(( $(date +%s) * 1000 + 7 ))
CONV_ID=424201
MSG_ID=424202
PROV_ID=424203

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    db_exec "DELETE FROM message_provider_ids WHERE id=$PROV_ID;
             DELETE FROM messages WHERE id=$MSG_ID OR conversation_id=$CONV_ID;
             DELETE FROM conversation_notifications WHERE conversation_id=$CONV_ID;
             DELETE FROM conversation_recipients WHERE conversation_id=$CONV_ID;
             DELETE FROM conversations WHERE id=$CONV_ID;" 2>/dev/null || true
}
trap cleanup EXIT

# Start from an empty install so the fixture is the only data in the database.
adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
adb_ shell pm clear "$PKG" >/dev/null 2>&1 || true
for perm in SEND_SMS RECEIVE_SMS READ_SMS READ_CONTACTS READ_PHONE_STATE; do
    adb_ shell pm grant "$PKG" "android.permission.$perm" >/dev/null 2>&1 || true
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_su "cmd role add-role-holder android.app.role.SMS $PKG" >/dev/null 2>&1 || true

# One launch builds the current schema; stop before touching it.
adb_ shell am start -n "$ACT" >/dev/null 2>&1
VERSION=""
for _ in $(seq 1 30); do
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

# Seed a conversation and a row in each child table, with an orphan-free link.
db_exec "
INSERT INTO conversations(id,address,name,snippet,timestamp,unread_count,last_is_me)
    VALUES($CONV_ID,'$ADDR','$MARK','keep me',$NOW,0,0);
INSERT INTO messages(id,conversation_id,body,timestamp,is_me,status,transport,address)
    VALUES($MSG_ID,$CONV_ID,'history $MARK',$NOW,0,'received','sms','$ADDR');
INSERT INTO conversation_notifications(conversation_id,notifications_enabled)
    VALUES($CONV_ID,0);
INSERT INTO conversation_recipients(conversation_id,address)
    VALUES($CONV_ID,'$ADDR');
INSERT INTO message_provider_ids(id,message_id,transport,sys_id)
    VALUES($PROV_ID,$MSG_ID,'sms',987654321);
"

# Rewind the schema to v25: old conversations (UNIQUE address), messages
# without v30's starred column, notifications without v29's sound column.
db_exec "
CREATE TABLE conversations_v25(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    address TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    snippet TEXT NOT NULL DEFAULT '',
    timestamp INTEGER NOT NULL DEFAULT 0,
    unread_count INTEGER NOT NULL DEFAULT 0,
    last_is_me INTEGER NOT NULL DEFAULT 0,
    archived INTEGER NOT NULL DEFAULT 0,
    blocked INTEGER NOT NULL DEFAULT 0,
    blocked_at INTEGER NOT NULL DEFAULT 0,
    pinned INTEGER NOT NULL DEFAULT 0,
    draft TEXT NOT NULL DEFAULT '',
    draft_date INTEGER NOT NULL DEFAULT 0,
    deleted_at INTEGER NOT NULL DEFAULT 0,
    deleted_reason TEXT NOT NULL DEFAULT 'manual',
    group_title TEXT NOT NULL DEFAULT '');
INSERT INTO conversations_v25
    SELECT id,address,name,snippet,timestamp,unread_count,last_is_me,
           archived,blocked,blocked_at,pinned,draft,draft_date,
           deleted_at,deleted_reason,group_title FROM conversations;
DROP TABLE conversations;
ALTER TABLE conversations_v25 RENAME TO conversations;
CREATE INDEX idx_conversations_list ON conversations(deleted_at, pinned, timestamp);
CREATE INDEX idx_conversations_archived ON conversations(archived) WHERE deleted_at=0;

CREATE TABLE messages_v25(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    body TEXT NOT NULL,
    timestamp INTEGER NOT NULL,
    is_me INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'sent',
    media_type TEXT NOT NULL DEFAULT 'text',
    media_uri TEXT NOT NULL DEFAULT '',
    reactions TEXT NOT NULL DEFAULT '',
    sys_id INTEGER NOT NULL DEFAULT 0,
    transport TEXT NOT NULL DEFAULT 'sms',
    delivered_at INTEGER NOT NULL DEFAULT 0,
    locked INTEGER NOT NULL DEFAULT 0,
    sub_id INTEGER NOT NULL DEFAULT -1,
    deleted_at INTEGER NOT NULL DEFAULT 0,
    blocked_reason TEXT NOT NULL DEFAULT '',
    address TEXT NOT NULL DEFAULT '');
INSERT INTO messages_v25
    SELECT id,conversation_id,body,timestamp,is_me,status,media_type,media_uri,
           reactions,sys_id,transport,delivered_at,locked,sub_id,deleted_at,
           blocked_reason,address FROM messages;
DROP TABLE messages;
ALTER TABLE messages_v25 RENAME TO messages;
CREATE INDEX idx_messages_conversation ON messages(conversation_id);
CREATE INDEX idx_messages_conv_ts ON messages(conversation_id, timestamp);

CREATE TABLE conversation_notifications_v25(
    conversation_id INTEGER PRIMARY KEY REFERENCES conversations(id) ON DELETE CASCADE,
    notifications_enabled INTEGER NOT NULL DEFAULT 1);
INSERT INTO conversation_notifications_v25
    SELECT conversation_id,notifications_enabled FROM conversation_notifications;
DROP TABLE conversation_notifications;
ALTER TABLE conversation_notifications_v25 RENAME TO conversation_notifications;

DROP TABLE IF EXISTS category_rules;
PRAGMA user_version=25;
"

if [ "$(db_query 'PRAGMA user_version;' | head -1)" = "25" ]; then
    ok "fixture downgraded to v25 with seeded rows"
else
    bad "fixture did not reach v25"
    exit 1
fi

adb_ shell am start -n "$ACT" >/dev/null 2>&1
AFTER=""
for _ in $(seq 1 40); do
    AFTER=$(db_query "PRAGMA user_version;" 2>/dev/null | head -1)
    [ -n "$AFTER" ] && [ "$AFTER" -ge 26 ] 2>/dev/null && break
    sleep 0.5
done
sleep 1
if [ -n "$AFTER" ] && [ "$AFTER" -ge 26 ] 2>/dev/null; then
    ok "upgrade from v25 completed (now v$AFTER)"
else
    bad "upgrade did not complete (version '$AFTER')"
fi

if [ "$(db_query "SELECT count(*) FROM conversations WHERE id=$CONV_ID AND address='$ADDR';")" = "1" ]; then
    ok "conversation row survived the rebuild"
else
    bad "conversation row was lost"
fi

if [ "$(db_query "SELECT body FROM messages WHERE id=$MSG_ID AND conversation_id=$CONV_ID;")" = "history $MARK" ]; then
    ok "message row survived the rebuild"
else
    bad "message row was wiped by the rebuild"
fi

if [ "$(db_query "SELECT notifications_enabled FROM conversation_notifications WHERE conversation_id=$CONV_ID;")" = "0" ]; then
    ok "conversation_notifications row survived the rebuild"
else
    bad "conversation_notifications row was wiped by the rebuild"
fi

if [ "$(db_query "SELECT count(*) FROM conversation_recipients WHERE conversation_id=$CONV_ID AND address='$ADDR';")" = "1" ]; then
    ok "conversation_recipients row survived the rebuild"
else
    bad "conversation_recipients row was wiped by the rebuild"
fi

if [ "$(db_query "SELECT sys_id FROM message_provider_ids WHERE id=$PROV_ID AND message_id=$MSG_ID;")" = "987654321" ]; then
    ok "message_provider_ids row survived the rebuild"
else
    bad "message_provider_ids row was wiped by the rebuild"
fi

FKC=$(db_query "PRAGMA foreign_key_check;" | tr -d '\r')
if [ -z "$FKC" ]; then
    ok "foreign_key_check is clean"
else
    bad "foreign_key_check reported: $FKC"
fi

CONSTRAINT=$(db_query "SELECT sql FROM sqlite_master WHERE type='table' AND name='conversations';" | tr -d '\r')
case "$CONSTRAINT" in
    *"address TEXT NOT NULL UNIQUE"*) bad "UNIQUE(address) is still on conversations" ;;
    *"address TEXT NOT NULL"*) ok "UNIQUE(address) was dropped" ;;
    *) bad "could not read the rebuilt conversations schema" ;;
esac

if [ -n "$(adb_ shell pidof "$PKG" 2>/dev/null | tr -d '\r')" ]; then
    ok "the app is still running after the upgrade"
else
    bad "the app is not running after the upgrade"
fi

echo
printf '  %s passed, %s failed\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
