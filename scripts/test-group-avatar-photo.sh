#!/usr/bin/env bash
# A group's avatar must show its members' contact photos, not their initials.
#
# Reported: Carlos Diaz was saved with a picture, but the group's icon showed
# the letter "C" for him. The composite avatar keyed each slot on the generated
# title plus the initial, which is not a phone number, so the contact lookup
# always missed.
#
# Seeds a two-member group whose first member has a photo and no 1:1 thread, so
# only the group icon can ask for that picture, and asserts the thumbnail was
# fetched for it.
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
ADDRESS_A="+1555989$(printf '%04d' $(( STAMP % 10000 )))"
ADDRESS_B="+1555990$(printf '%04d' $(( STAMP % 10000 )))"
NAME_A="Group Photo Probe $STAMP"
NAME_B="Second Member $STAMP"
TITLE="$NAME_A, $NAME_B"
CONVO=""
CID_A=""
PHOTO_ID=""
FIXTURE="$TMP/group-avatar-photo.png"

adb_ shell "run-as '$PKG' true" >/dev/null 2>&1 || {
    printf 'The installed %s is not debuggable; this script reads its store via run-as.\n' "$PKG"
    exit 1
}
sq() { printf '%s' "$1" | adb_ shell "sqlite3 $DB" 2>/dev/null | tr -d '\r'; }
app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ -n "$CONVO" ]; then
        app_sql "DELETE FROM messages WHERE conversation_id=$CONVO;
                 DELETE FROM conversation_recipients WHERE conversation_id=$CONVO;
                 DELETE FROM conversations WHERE id=$CONVO;" >/dev/null 2>&1 || true
    fi
    adb_ shell "content delete --uri content://com.android.contacts/raw_contacts --where \"sourceid LIKE 'groupphoto-%'\"" >/dev/null 2>&1 || true
    if [ -n "$CID_A" ] && [ -n "$PHOTO_ID" ]; then
        adb_ shell "run-as '$PKG' rm -f cache/image_source/contact_${CID_A}_${PHOTO_ID}" >/dev/null 2>&1 || true
    fi
    adb_ shell "rm -f '/data/local/tmp/$(basename "$FIXTURE")'" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Fixture: a two-member group whose first member has a photo"
adb_ shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_name:s:groupphoto --bind account_type:s:com.local --bind sourceid:s:groupphoto-$STAMP" >/dev/null
RID=$(adb_ shell "content query --uri content://com.android.contacts/raw_contacts --projection _id --where \"sourceid='groupphoto-$STAMP'\"" 2>/dev/null \
    | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1 | tr -d '\r')
[ -n "$RID" ] || { fail 'could not seed the contact'; exit 1; }
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:\"$NAME_A\" --bind data10:i:0" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$ADDRESS_A --bind data2:i:2 --bind is_primary:i:1" >/dev/null
adb_ shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RID --bind mimetype:s:vnd.android.cursor.item/photo" >/dev/null
ROW=$(sq "SELECT _id FROM data WHERE raw_contact_id=$RID AND mimetype_id=(SELECT _id FROM mimetypes WHERE mimetype='vnd.android.cursor.item/photo') LIMIT 1;")
CID_A=$(sq "SELECT contact_id FROM raw_contacts WHERE _id=$RID;")
[ -n "$ROW" ] && [ -n "$CID_A" ] || { fail 'could not reach the photo row'; exit 1; }

adb_ exec-out screencap -p > "$FIXTURE" 2>/dev/null
[ -s "$FIXTURE" ] || { fail 'could not capture a PNG fixture'; exit 1; }
HEX=$(python3 -c "import sys; print(open(sys.argv[1], 'rb').read().hex())" "$FIXTURE")
sq "UPDATE data SET data15=X'$HEX', data14=NULL, data_version=data_version+1 WHERE _id=$ROW;
    UPDATE contacts SET photo_id=$ROW, photo_file_id=NULL WHERE _id=$CID_A;" >/dev/null
VER=$(sq "SELECT version FROM raw_contacts WHERE _id=$RID;")
adb_ shell "content update --uri content://com.android.contacts/raw_contacts/$RID --bind version:i:$VER" >/dev/null 2>&1 || true
PHOTO_ID=$ROW
PHOTO_URI=$(adb_ shell "content query --uri content://com.android.contacts/contacts/$CID_A --projection photo_uri" 2>/dev/null \
    | sed -n 's/.*photo_uri=\([^,]*\).*/\1/p' | tr -d '\r')
if [ -n "$PHOTO_URI" ]; then
    pass "the first member carries a photo ($PHOTO_URI)"
else
    fail 'the seeded contact has no photo_uri'
    exit 1
fi

app_sql "INSERT OR REPLACE INTO conversations(address,name,snippet,timestamp,unread_count,group_title)
         VALUES('$ADDRESS_A','$TITLE','group photo',${STAMP}000,0,'$TITLE');" >/dev/null 2>&1
CONVO=$(app_sql "SELECT id FROM conversations WHERE address='$ADDRESS_A';")
[ -n "$CONVO" ] || { fail 'could not seed the conversation'; exit 1; }
app_sql "INSERT OR IGNORE INTO conversation_recipients(conversation_id,address) VALUES($CONVO,'$ADDRESS_A');
         INSERT OR IGNORE INTO conversation_recipients(conversation_id,address) VALUES($CONVO,'$ADDRESS_B');
         INSERT INTO messages(conversation_id,body,timestamp,is_me,status)
         VALUES($CONVO,'group photo probe',${STAMP}000,0,'received');" >/dev/null 2>&1
if [ "$(app_sql "SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=$CONVO;")" = "2" ]; then
    pass 'the conversation has two recipients'
else
    fail 'could not seed two recipients'
    exit 1
fi

info "The list's group icon asks for the member's picture"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell "run-as '$PKG' rm -f cache/image_source/contact_${CID_A}_${PHOTO_ID}" >/dev/null 2>&1 || true
adb_ shell "run-as '$PKG' rm -f shared_prefs/messages_contact_photos.xml" >/dev/null 2>&1 || true
adb_ logcat -b main -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1

SIZE=""
for _ in $(seq 1 15); do
    SIZE=$(adb_ shell "run-as '$PKG' stat -c %s cache/image_source/contact_${CID_A}_${PHOTO_ID} 2>/dev/null" | tr -d '\r')
    [ -n "$SIZE" ] && [ "$SIZE" -gt 0 ] 2>/dev/null && break
    sleep 1
done
if [ -n "$SIZE" ] && [ "$SIZE" -gt 0 ] 2>/dev/null; then
    pass "the group icon fetched the member's photo ($SIZE bytes)"
else
    fail "the group icon showed an initial instead of the member's photo"
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
