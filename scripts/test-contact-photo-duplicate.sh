#!/usr/bin/env bash
# A number saved on two contacts must still show its picture.
#
# Reported on a real phone: avatars came up as initials while the same build
# looked right on the demo AVD. The list's batch wrote ContactPhotoStore for
# every conversation through the contact index, which refuses a number owned by
# more than one contact -- and a phone book keeps the same person twice (a
# synced copy, a merged raw contact). The "no photo" entry it stored then
# stopped PersonAvatar before its phone_lookup fallback, even when one of the
# copies had a picture.
#
# Seeds exactly that shape -- two contacts on one number, a photo on one of
# them -- and asserts the photo URI and its thumbnail reach the app. Removes
# everything on exit.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1

PROVIDER_DIR=/data/user/0/com.android.providers.contacts
DB=$PROVIDER_DIR/databases/contacts2.db
STAMP=$(date +%s)
ADDRESS="+1555986$(printf '%04d' $(( STAMP % 10000 )))"
FIXTURE="$TMP/contact-photo-duplicate.png"
CID_A=""

adb_ shell "test -f $DB" || {
    printf 'The contacts provider database is missing on %s.\n' "$ANDROID_SERIAL"
    exit 1
}
adb_ shell "run-as '$PKG' true" >/dev/null 2>&1 || {
    printf 'The installed %s is not debuggable; this script reads its store via run-as.\n' "$PKG"
    exit 1
}

# The provider's own writes are quoted through adb, so SQL goes in on stdin
# instead: no shell layer to mangle a photo's hex blob or an X'..' literal.
sq() { printf '%s' "$1" | adb_ shell "sqlite3 $DB" 2>/dev/null | tr -d '\r'; }
app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
store_entry() {
    adb_ shell "run-as '$PKG' cat shared_prefs/messages_contact_photos.xml 2>/dev/null" \
        | tr -d '\r' | grep -F "name=\"$ADDRESS\"" | head -1
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid LIKE 'phototest-%'\"" >/dev/null 2>&1 || true
    app_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS'); DELETE FROM conversations WHERE address='$ADDRESS';" >/dev/null 2>&1 || true
    if [ -n "$CID_A" ]; then
        adb_ shell "run-as '$PKG' rm -f cache/image_source/contact_${CID_A}_*" >/dev/null 2>&1 || true
    fi
    adb_ shell "rm -f '/data/local/tmp/$(basename "$FIXTURE")'" >/dev/null 2>&1 || true
}
trap cleanup EXIT

seed_raw() { # sourceid, display name -> raw contact id
    adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:phototest --bind account_type:s:com.local --bind sourceid:s:$1" >/dev/null
    local rid
    rid=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='$1'\"" 2>/dev/null \
        | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1 | tr -d '\r')
    [ -n "$rid" ] || return 1
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$rid --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$2\" --bind data10:i:0" >/dev/null
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$rid --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$ADDRESS --bind data2:i:2 --bind is_primary:i:1" >/dev/null
    echo "$rid"
}

add_photo() { # raw contact id, hex
    adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$1 --bind mimetype:s:vnd.android.cursor.item/photo" >/dev/null
    local row cid ver
    row=$(sq "SELECT _id FROM data WHERE raw_contact_id=$1 AND mimetype_id=(SELECT _id FROM mimetypes WHERE mimetype='vnd.android.cursor.item/photo') LIMIT 1;")
    cid=$(sq "SELECT contact_id FROM raw_contacts WHERE _id=$1;")
    [ -n "$row" ] && [ -n "$cid" ] || return 1
    sq "UPDATE data SET data15=X'$2', data14=NULL, data_version=data_version+1 WHERE _id=$row;
        UPDATE contacts SET photo_id=$row, photo_file_id=NULL WHERE _id=$cid;"
    ver=$(sq "SELECT version FROM raw_contacts WHERE _id=$1;")
    adb_ shell "content update --uri content://com.android.contacts/raw_contacts/$1 --bind version:i:$ver" >/dev/null 2>&1 || true
    echo "$cid"
}

info "Fixture: one number on two contacts, a photo on one of them"
CIDS=$(adb_ shell "content query --uri content://com.android.contacts/data/phones --projection contact_id:data1 --where \"data1='$ADDRESS'\"" 2>/dev/null | grep -c "data1=$ADDRESS")
[ "$CIDS" = "0" ] || { fail "the probe number $ADDRESS is already in Contacts"; exit 1; }

RID_A=$(seed_raw "phototest-a-$STAMP" "Photo Probe") || { fail 'could not seed the first contact'; exit 1; }
RID_B=$(seed_raw "phototest-b-$STAMP" "Photo Probe Duplicate") || { fail 'could not seed the duplicate contact'; exit 1; }

CID_A=$(sq "SELECT contact_id FROM raw_contacts WHERE _id=$RID_A;")
CID_B=$(sq "SELECT contact_id FROM raw_contacts WHERE _id=$RID_B;")
if [ -n "$CID_A" ] && [ -n "$CID_B" ] && [ "$CID_A" != "$CID_B" ]; then
    pass "the number is owned by two contacts ($CID_A, $CID_B)"
else
    fail "the fixture did not produce two contacts (${CID_A:-?}, ${CID_B:-?})"
    exit 1
fi

adb_ exec-out screencap -p > "$FIXTURE" 2>/dev/null
if [ ! -s "$FIXTURE" ]; then
    fail 'could not capture a PNG fixture'
    exit 1
fi
HEX=$(python3 -c "import sys; print(open(sys.argv[1], 'rb').read().hex())" "$FIXTURE")
add_photo "$RID_A" "$HEX" >/dev/null || { fail 'could not attach the photo'; exit 1; }
PHOTO_URI=$(adb_ shell "content query --uri content://com.android.contacts/contacts/$CID_A --projection photo_uri" 2>/dev/null \
    | sed -n 's/.*photo_uri=\([^,]*\).*/\1/p' | tr -d '\r')
if [ -n "$PHOTO_URI" ]; then
    pass "the contact carries a photo ($PHOTO_URI)"
else
    fail 'the seeded contact has no photo_uri'
    exit 1
fi

info "A conversation addressed as that number"
# Old timestamp on purpose: the row sorts to the bottom of the list and is
# never composed, so the store entry for it can only come from the batch fill.
# A visible row resolves on its own as well, and that race can mask the bug.
APP_TS=1000000000000
app_sql "INSERT OR REPLACE INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$ADDRESS','Photo duplicate probe','Photo',$APP_TS,0);" >/dev/null 2>&1
CONVO=$(app_sql "SELECT id FROM conversations WHERE address='$ADDRESS';")
app_sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status) VALUES($CONVO,'photo duplicate probe',$APP_TS,0,'received');" >/dev/null 2>&1
[ -n "$CONVO" ] || { fail 'could not seed the conversation'; exit 1; }

info "The batch resolves the picture despite the duplicate"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell "run-as '$PKG' rm -f shared_prefs/messages_contact_photos.xml" >/dev/null 2>&1 || true
adb_ logcat -b main -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1

BATCHED=0
for _ in $(seq 1 15); do
    if adb_ logcat -d -s ContactPhotos:D 2>/dev/null | grep -q "batch="; then
        BATCHED=1
        break
    fi
    sleep 1
done
if [ "$BATCHED" = "1" ]; then
    pass 'the list ran the avatar batch'
else
    fail 'the list never ran the avatar batch'
fi

ENTRY=$(store_entry)
if [ -z "$ENTRY" ]; then
    fail 'the address never reached the photo store'
elif printf '%s' "$ENTRY" | grep -q 'content://'; then
    pass 'the store kept the photo for the duplicated number'
else
    fail "the store recorded no photo for a contact that has one: $ENTRY"
fi

info "The chat header draws the same picture"
PHOTO_ID=$(sq "SELECT photo_id FROM contacts WHERE _id=$CID_A;")
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -b main -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDRESS" >/dev/null 2>&1
SIZE=""
for _ in $(seq 1 10); do
    SIZE=$(adb_ shell "run-as '$PKG' stat -c %s cache/image_source/contact_${CID_A}_${PHOTO_ID} 2>/dev/null" | tr -d '\r')
    [ -n "$SIZE" ] && [ "$SIZE" -gt 0 ] 2>/dev/null && break
    sleep 1
done
if [ -n "$SIZE" ] && [ "$SIZE" -gt 0 ] 2>/dev/null; then
    pass "the chat header fetched the picture ($SIZE bytes)"
else
    fail 'the chat header drew no picture for the duplicated number'
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
