#!/usr/bin/env bash
# A backup has to survive a version change in both directions (#604).
#
# The schema only moves forward. An OLDER backup has to restore by upgrading it
# in place (1.0.33's database into this build), and a NEWER backup must never be
# swapped in: SQLiteOpenHelper refuses to open it, which used to leave the app on
# a database it could not read and to lose the history.
#
# Flow:
#   1. seed a conversation with 2 unread, a blocked sender and a blocklist row,
#   2. save a real unencrypted backup through Settings,
#   3. pull it, strip the two v34/v35 additions and set user_version=33 — the
#      schema v1.0.33 wrote — and restore it with "Restore (replace all)",
#   4. assert the rows came back and the database is now v35 (upgraded),
#   5. pull the same backup again, set user_version=36 and add a marker thread,
#      and restore it with "Restore (replace all)",
#   6. assert the marker and the original rows are both present and the live
#      database is still v35 — the newer file was imported row by row, not swapped.
#
# Step 6 fails on the pre-fix build: the v36 file became the live database, the
# next open threw "Can't downgrade", and the restart parked it, leaving the app
# empty. Step 3 is the backward-compatibility guarantee.
#
# Run: scripts/test-backup-version-compat.sh
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

DIR="/sdcard/Documents/Messages"
PREFS="/data/data/$PKG/shared_prefs/messages_settings.xml"
LIVE="+15551234101"
BLOCKED="+15551234102"
NEWER="+15551234103"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
sqlfile() { # host-side sqlite via python (no sqlite3 CLI on this host)
    python3 - "$1" "$2" <<'PY'
import sqlite3, sys
db = sqlite3.connect(sys.argv[1])
db.executescript(sys.argv[2])
db.commit()
db.close()
PY
}
ver() { python3 - "$1" <<'PY'
import sqlite3, sys
print(sqlite3.connect(sys.argv[1]).execute("PRAGMA user_version").fetchone()[0])
PY
}

purge_provider() {
    adb_ shell content delete --uri content://sms --where "address='$1'" >/dev/null 2>&1 || true
}
purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$1');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$1';" >/dev/null
    sql "DELETE FROM blocked_numbers WHERE number='$1';" >/dev/null
    purge_provider "$1"
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    for a in "$LIVE" "$BLOCKED" "$NEWER"; do purge "$a"; done
    adb_ shell "rm -f $DIR/messages_backup_*.db" >/dev/null 2>&1
    close_documents_ui
}
trap cleanup EXIT

seed() { # address, name, unread, blocked, count
    local addr="$1" name="$2" unread="$3" blocked="$4" n="$5"
    local now cid i ts
    now=$(( $(date +%s) * 1000 ))
    purge "$addr"
    sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,blocked,blocked_at)
         VALUES('$addr','$name','fixture',$now,$unread,0,$blocked,$now);" >/dev/null
    cid=$(sql "SELECT id FROM conversations WHERE address='$addr';")
    [ -n "$cid" ] || return 1
    for i in $(seq 1 "$n"); do
        ts=$(( now - (n - i) * 60000 ))
        sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address)
             VALUES($cid,'fixture $i',$ts,0,'received','sms',-1,'$addr');" >/dev/null
    done
    [ "$blocked" = "1" ] && sql "INSERT OR IGNORE INTO blocked_numbers(number,timestamp) VALUES('$addr',$now);" >/dev/null
    echo "$cid"
}
num() { sql "SELECT $2 FROM conversations WHERE address='$1';"; }

export_backup() { # writes a new .db in Documents/Messages, echoes its name
    local name=""
    adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
    adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true
    close_documents_ui
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
    sleep 4
    scroll_to_layout "Backup messages" || return 1
    tap_layout "Backup messages" >/dev/null || return 1
    sleep 1
    # Empty PIN fields mean "no PIN", which writes the RAW SQLite file.
    tap_layout_exact "Save" >/dev/null || return 1
    sleep 1
    wait_layout_has "not be encrypted" 6 || return 1
    tap_layout "Back up anyway" >/dev/null || return 1
    sleep 4
    name=$(adb_ shell "ls $DIR" 2>/dev/null | tr -d '\r' | grep 'messages_backup_.*\.db' | sort | tail -1)
    [ -n "$name" ] || return 1
    printf '%s' "$name"
}

import_replace() { # file name
    local name="$1" found=0
    close_documents_ui
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
    sleep 4
    scroll_to_layout "Import messages" || { fail "Import messages row not found"; return 1; }
    tap_layout "Import messages" >/dev/null || { fail "could not open the import picker"; return 1; }
    sleep 2
    wait_layout_has "Choose backup to import" 8 || { fail "backup source chooser not shown"; return 1; }
    tap_layout_exact "Continue" >/dev/null || { fail "Continue not found"; return 1; }
    sleep 3
    for _ in $(seq 1 10); do
        if layout_center_exact "$name" >/dev/null 2>&1; then found=1; break; fi
        adb_ shell input swipe 540 1800 540 700 400
        sleep 1
    done
    [ "$found" = "1" ] || { fail "$name not in the picker"; return 1; }
    tap_layout_exact "$name" >/dev/null || { fail "could not pick $name"; return 1; }
    sleep 3
    wait_layout_has "Import backup" 8 || { fail "Import backup dialog not shown"; return 1; }
    tap_layout_exact "Restore (replace all)" >/dev/null || { fail "restore mode not found"; return 1; }
    sleep 1
    tap_layout_exact "Import" >/dev/null || { fail "Import button not found"; return 1; }
    sleep 12
    return 0
}

check() { # label address column expected
    local got
    got=$(num "$2" "$3")
    if [ "$got" = "$4" ]; then pass "$1 ($3=$got)"; else fail "$1: expected $3=$4, got '${got:-<missing>}'"; fi
}

for p in READ_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
adb_ root >/dev/null 2>&1
adb_ wait-for-device; sleep 1
adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true
close_documents_ui
adb_ shell logcat -b crash -c >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"; sleep 1
# A previous (broken) downgrade leaves the "this build is older" notice up,
# which would otherwise hide Settings for the whole run.
adb_ shell "run-as $PKG rm -f shared_prefs/db_compatibility.xml" >/dev/null 2>&1
adb_ shell "rm -f $DIR/messages_backup_*.db" >/dev/null 2>&1
adb_ shell "sed -i 's#name=\"privacy_mode\" value=\"true\"#name=\"privacy_mode\" value=\"false\"#' $PREFS" >/dev/null 2>&1
adb_ shell "sed -i 's#\\(name=\"backup_tree_uri\">\\)[^<]*#\\1#' $PREFS" >/dev/null 2>&1
adb_ shell "sed -i 's#</map>#    <boolean name=\"participants_migrated\" value=\"true\" />\\n</map>#' $PREFS" >/dev/null 2>&1

info "Set up: a half-read thread and a blocked sender with its blocklist row"
seed "$LIVE" "Compat Live" 2 0 5 >/dev/null || { fail "could not seed the live thread"; exit 1; }
seed "$BLOCKED" "Compat Blocked" 0 1 2 >/dev/null || { fail "could not seed the blocked sender"; exit 1; }
pass "seeded 2 unread of 5, and a blocked sender"

info "Save a real unencrypted backup, then craft a v1.0.33 file from it"
NAME=$(export_backup) || { fail "no .db backup written"; exit 1; }
pass "backup written ($NAME)"
adb_ pull "$DIR/$NAME" "$TMP/$NAME" >/dev/null 2>&1 || { fail "could not pull the backup"; exit 1; }
[ "$(ver "$TMP/$NAME")" = "35" ] \
    && pass "the app wrote schema v35" \
    || fail "the app wrote schema v$(ver "$TMP/$NAME") (expected 35)"

V33="messages_backup_v33_$(date +%s).db"
cp "$TMP/$NAME" "$TMP/$V33"
sqlfile "$TMP/$V33" "
    ALTER TABLE conversations DROP COLUMN category;
    DROP TABLE IF EXISTS category_rules;
    PRAGMA user_version=33;"
[ "$(ver "$TMP/$V33")" = "33" ] \
    && pass "the fixture reports schema v33 with v34/v35 additions removed" \
    || { fail "could not craft the v33 fixture"; exit 1; }
adb_ push "$TMP/$V33" "$DIR/$V33" >/dev/null 2>&1 || { fail "could not push the v33 fixture"; exit 1; }

info "1. A v1.0.33 backup restores into this build (upgraded in place)"
import_replace "$V33" || exit 1
[ "$(sql 'PRAGMA user_version;')" = "35" ] \
    && pass "the restored database was upgraded to v35" \
    || fail "the restored database reports v$(sql 'PRAGMA user_version;') (expected 35)"
[ -n "$(sql "SELECT name FROM sqlite_master WHERE type='table' AND name='category_rules';")" ] \
    && pass "the v35 table the upgrade ladder creates is present" \
    || fail "category_rules was not created by the upgrade"
[ -n "$(sql "SELECT name FROM pragma_table_info('conversations') WHERE name='category';")" ] \
    && pass "the v34 column the upgrade ladder adds is present" \
    || fail "the category column was not added by the upgrade"
check "the restored thread kept its unread count" "$LIVE" unread_count 2
check "the blocked sender came back blocked" "$BLOCKED" blocked 1
[ "$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id=(SELECT id FROM conversations WHERE address='$LIVE');")" = "5" ] \
    && pass "all five messages came back" \
    || fail "messages are missing after the upgrade"
[ -n "$(sql "SELECT number FROM blocked_numbers WHERE number='$BLOCKED';")" ] \
    && pass "the blocklist row came back" \
    || fail "the blocklist row is missing"

info "2. A newer backup must not replace the live database"
V36="messages_backup_v36_$(date +%s).db"
cp "$TMP/$NAME" "$TMP/$V36"
NOW=$(( $(date +%s) * 1000 ))
sqlfile "$TMP/$V36" "
    PRAGMA user_version=36;
    INSERT INTO conversations(address,name,snippet,timestamp,unread_count)
        VALUES('$NEWER','Newer Marker','newer marker',$NOW,1);
    INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address)
        VALUES(last_insert_rowid(),'newer marker',$NOW,0,'received','sms',-1,'$NEWER');"
[ "$(ver "$TMP/$V36")" = "36" ] \
    && pass "the fixture reports schema v36" \
    || { fail "could not craft the v36 fixture"; exit 1; }
adb_ push "$TMP/$V36" "$DIR/$V36" >/dev/null 2>&1 || { fail "could not push the v36 fixture"; exit 1; }

import_replace "$V36" || exit 1
[ "$(sql 'PRAGMA user_version;')" = "35" ] \
    && pass "the live database is still v35 (the newer file was not swapped in)" \
    || fail "the live database became v$(sql 'PRAGMA user_version;') - the newer file was swapped in"
[ -n "$(num "$NEWER" id)" ] \
    && pass "the marker thread from the newer backup was imported" \
    || fail "the newer backup's messages were not imported"
check "the original thread survived" "$LIVE" unread_count 2
check "the blocked sender survived" "$BLOCKED" blocked 1

info "3. The app still opens on its database after the newer import"
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 6
if wait_layout_has "Compat Live" 8 || layout_has "Messages"; then
    pass "the conversation list opened"
else
    fail "the app did not reach its conversation list"
fi
[ -n "$(num "$LIVE" id)" ] && [ -n "$(num "$NEWER" id)" ] \
    && pass "both threads are still there after a restart" \
    || fail "a restart lost the restored history"

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed during the version-compatibility run"
else
    pass "no crashes"
fi

printf '\nPASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
