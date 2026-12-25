#!/usr/bin/env bash
# Regression for #604 — a restore has to keep the read state and the blocklist.
#
# The reporter restored a backup and got every message back unread: a thread
# with 80 messages read as 80 unread, and a sender they had blocked came back
# in the Inbox. A database backup stores read state as the conversation's
# unread_count and blocking as a flag plus a blocklist row, so a merge can carry
# both — it must not re-derive unread from the rows it inserts.
#
# Flow: seed three conversations in the app database (2 unread of 5, all read,
# and a blocked sender), save an unencrypted backup through Settings, remove the
# first and the blocked one from the live database, import the file with the
# default "Merge with existing messages", and read the database back.
#
# Run: scripts/test-restore-state.sh   (emulator-5558)
set -uo pipefail
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS+1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL+1)); }

DIR="/sdcard/Documents/Messages"
PREFS="/data/data/$PKG/shared_prefs/messages_settings.xml"

# Two unread out of five: the count a restore used to replace with the total.
UNREAD="+15551234041"
# Three, all read: a restore must not make it unread either.
READ="+15551234042"
# Blocked, with its blocklist row: it belongs under Spam & blocked.
BLOCKED="+15551234043"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

# The number one notification carries; the launcher sums these for the badge.
number_for_id() {
    adb_ shell "dumpsys notification --noredact" 2>/dev/null | tr -d '\r' | awk -v want="$1" -v pkg="$PKG" '
        /NotificationRecord\(/ { i=($0 ~ ("pkg=" pkg)); if (i) { match($0, /id=[0-9-]+/); id=substr($0, RSTART+3, RLENGTH-3) } }
        i && id == want && /^[[:space:]]+number=/ { gsub(/[^0-9]/, "", $0); print $0; exit }
    '
}

purge_provider() {
    # An import mirrors its rows into the system SMS store, so a fixture left
    # there comes back on the next reconcile.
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
    for a in "$UNREAD" "$READ" "$BLOCKED"; do purge "$a"; done
    adb_ shell "rm -f $DIR/messages_backup_*.db" >/dev/null 2>&1
}
trap cleanup EXIT

seed() { # address, name, unread_count, blocked, message count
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
    if [ "$blocked" = "1" ]; then
        sql "INSERT OR IGNORE INTO blocked_numbers(number,timestamp) VALUES('$addr',$now);" >/dev/null
    fi
    echo "$cid"
}

num() { sql "SELECT $2 FROM conversations WHERE address='$1';"; }

info "Set up: permissions, role, a clean database for the three fixtures"
for p in READ_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1
# Needed for the prefs sed; Documents itself is writable without it.
adb_ root >/dev/null 2>&1
adb_ wait-for-device; sleep 1
close_documents_ui
adb_ shell am force-stop "$PKG"; sleep 1
adb_ shell "rm -f $DIR/messages_backup_*.db" >/dev/null 2>&1
# A privacy-mode backup is refused, and a custom tree would move the file.
adb_ shell "sed -i 's#name=\"privacy_mode\" value=\"true\"#name=\"privacy_mode\" value=\"false\"#' $PREFS" >/dev/null 2>&1
adb_ shell "sed -i 's#\\(name=\"backup_tree_uri\">\\)[^<]*#\\1#' $PREFS" >/dev/null 2>&1
# The participant migration aborts startup on this image's SQLite before it has
# run once; a used install has the flag already.
adb_ shell "sed -i 's#</map>#    <boolean name=\"participants_migrated\" value=\"true\" />\\n</map>#' $PREFS" >/dev/null 2>&1

seed "$UNREAD" "Half Read" 2 0 5 >/dev/null || { fail "could not seed the half-read thread"; exit 1; }
seed "$READ" "All Read" 0 0 3 >/dev/null || { fail "could not seed the read thread"; exit 1; }
seed "$BLOCKED" "Blocked Sender" 0 1 2 >/dev/null || { fail "could not seed the blocked sender"; exit 1; }
pass "seeded 5 messages with 2 unread, 3 read, and a blocked sender"

info "1. Save an unencrypted backup of that state"
adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
sleep 4
scroll_to_layout "Backup messages" || { fail "Backup messages row not found"; exit 1; }
tap_layout "Backup messages" >/dev/null || { fail "could not open the backup dialog"; exit 1; }
sleep 1
# Empty PIN fields mean "no PIN", which writes the RAW SQLite file.
tap_layout_exact "Save" >/dev/null || { fail "Save not found"; exit 1; }
sleep 1
wait_layout_has "not be encrypted" 6 || { fail "no unencrypted warning"; exit 1; }
tap_layout "Back up anyway" >/dev/null || { fail "Back up anyway not found"; exit 1; }
sleep 4
NAME=$(adb_ shell "ls $DIR" 2>/dev/null | tr -d '\r' | grep 'messages_backup_.*\.db' | sort | tail -1)
[ -n "$NAME" ] && pass "backup written ($NAME)" || { fail "no .db backup written"; exit 1; }

info "2. Remove the half-read and the blocked thread, as after a reinstall"
adb_ shell am force-stop "$PKG"; sleep 1
sql "DELETE FROM messages WHERE conversation_id IN
     (SELECT id FROM conversations WHERE address IN ('$UNREAD','$BLOCKED'));" >/dev/null
sql "DELETE FROM conversations WHERE address IN ('$UNREAD','$BLOCKED');" >/dev/null
sql "DELETE FROM blocked_numbers WHERE number='$BLOCKED';" >/dev/null
[ -z "$(num "$UNREAD" id)" ] && [ -z "$(num "$BLOCKED" id)" ] \
    && pass "live database no longer holds the two restored threads" \
    || { fail "fixture removal did not take"; exit 1; }

info "3. Import with the default Merge mode"
close_documents_ui
adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
sleep 4
scroll_to_layout "Import messages" || { fail "Import messages row not found"; exit 1; }
tap_layout "Import messages" >/dev/null || { fail "could not open the import picker"; exit 1; }
sleep 2
# The import starts with a source chooser; Messages' own backup is the default.
wait_layout_has "Choose backup to import" 8 || { fail "backup source chooser not shown"; exit 1; }
tap_layout_exact "Continue" >/dev/null || { fail "Continue not found"; exit 1; }
sleep 3
found=0
for _ in $(seq 1 10); do
    if layout_center_exact "$NAME" >/dev/null 2>&1; then found=1; break; fi
    adb_ shell input swipe 540 1800 540 700 400
    sleep 1
done
[ "$found" = "1" ] && pass "backup file visible in the picker" || { fail "$NAME not in the picker"; exit 1; }
tap_layout_exact "$NAME" >/dev/null || { fail "could not pick $NAME"; exit 1; }
sleep 3
wait_layout_has "Import backup" 8 || { fail "Import backup dialog not shown"; exit 1; }
# Merge is the dialog's default; tapping Import is what a user does.
tap_layout_exact "Import" >/dev/null || { fail "Import button not found"; exit 1; }
sleep 10
pass "merge import accepted"

info "4. The database kept the state the backup described"
check() { # label address column expected
    local got
    got=$(num "$2" "$3")
    if [ "$got" = "$4" ]; then
        pass "$1 ($3=$got)"
    else
        fail "$1: expected $3=$4, got '${got:-<missing>}'"
    fi
}
check "the half-read thread came back with 2 unread, not 5" "$UNREAD" unread_count 2
check "the fully read thread stayed read" "$READ" unread_count 0
check "the blocked sender stayed blocked" "$BLOCKED" blocked 1

[ "$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id=(SELECT id FROM conversations WHERE address='$UNREAD');")" = "5" ] \
    && pass "all five restored messages are present" \
    || fail "restored messages are missing"

[ -n "$(num "$UNREAD" id)" ] && [ -n "$(num "$READ" id)" ] && [ -n "$(num "$BLOCKED" id)" ] \
    && pass "all three conversations exist after the merge" \
    || fail "a conversation did not come back"

if [ -n "$(sql "SELECT number FROM blocked_numbers WHERE number='$BLOCKED';")" ]; then
    pass "the blocked sender is on the blocklist"
else
    fail "the blocked sender is missing from the blocklist"
fi

check "the blocked thread is out of the inbox (not unread)" "$BLOCKED" unread_count 0

info "5. The restored unread reaches the launcher badge"
# A restored thread never had a card on this phone, and the badge is the sum of
# the live cards, so the import has to post one with its unread count (#604).
CID=$(num "$UNREAD" id)
N=""
for _ in $(seq 1 15); do
    N=$(number_for_id "$CID")
    [ "$N" = "2" ] && break
    sleep 1
done
[ "$N" = "2" ] \
    && pass "the restored thread posted its unread count ($N)" \
    || fail "no notification with number 2 for the restored thread (got '${N:-none}')"

echo
echo "Result: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
