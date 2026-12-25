#!/usr/bin/env bash
# Coil image-cache regression.
#
# Two provider-backed images were re-read and re-decoded on every cold start:
# a contact's full-size photo and `content://mms/part/<id>`. The app now serves
# contact photos from the provider's thumbnail stream and copies an MMS part to
# the app cache once. Both report themselves, so no screenshot is needed:
#
#   ImageFetch: kind=mms part=<id> cached=false|true ...
#   ImageFetch: kind=contact source=thumbnail ...
#
# The MMS fixture is a real part row in the telephony provider plus a message in
# the app's own database, so the whole path (provider read -> cache -> Coil) is
# exercised. Everything is removed on exit.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }

START=$(res_string access_start_chat)
[ -n "$START" ] || { printf 'env.sh: access_start_chat is missing\n'; exit 1; }

adb_ root >/dev/null 2>&1; adb_ wait-for-device; sleep 1
ADDRESS="+1555985$(date +%s | tail -c 5)"
STAMP=$(date +%s)
PART_NAME="image-cache-probe-$STAMP.png"
PART_PATH="/data/user_de/0/com.android.providers.telephony/app_parts/$PART_NAME"
PART_ID=""

app_sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
provider_sql() {
    adb_ shell "sqlite3 /data/data/com.android.providers.telephony/databases/mmssms.db \"$1\"" 2>/dev/null | tr -d '\r'
}
log_image_fetch() { adb_ logcat -d -s ImageFetch:D 2>/dev/null | tr -d '\r'; }

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    app_sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS'); DELETE FROM conversations WHERE address='$ADDRESS';" >/dev/null 2>&1 || true
    if [ -n "$PART_ID" ]; then
        provider_sql "DELETE FROM part WHERE _id=$PART_ID;" >/dev/null 2>&1 || true
        adb_ shell "run-as '$PKG' rm -f cache/image_source/mms_part_$PART_ID" >/dev/null 2>&1 || true
    fi
    adb_ shell "rm -f '$PART_PATH' /data/local/tmp/$(basename "$PART_PATH")" >/dev/null 2>&1 || true
}
trap cleanup EXIT

await_line() {
    local pattern="$1" i
    for i in $(seq 1 15); do
        if log_image_fetch | grep -q "$pattern"; then return 0; fi
        sleep 1
    done
    return 1
}

info "Fixture: one picture message backed by a real MMS part"
adb_ exec-out screencap -p > "$TMP/image-cache.png" 2>/dev/null
if [ ! -s "$TMP/image-cache.png" ]; then
    fail 'could not capture a PNG fixture'
    exit 1
fi
adb_ shell "mkdir -p /data/user_de/0/com.android.providers.telephony/app_parts" >/dev/null 2>&1
adb_ push "$TMP/image-cache.png" "/data/local/tmp/$PART_NAME" >/dev/null 2>&1
adb_ shell "cp '/data/local/tmp/$PART_NAME' '$PART_PATH' && chown radio:radio '$PART_PATH' && chmod 644 '$PART_PATH'" >/dev/null 2>&1
PART_ID=$(provider_sql "INSERT INTO part(mid,seq,ct,name,_data) VALUES(0,0,'image/png','$PART_NAME','$PART_PATH'); SELECT last_insert_rowid();")
if [ -n "$PART_ID" ]; then
    pass "the MMS part row was created (part $PART_ID)"
else
    fail 'could not create the MMS part row'
    exit 1
fi

app_sql "INSERT OR REPLACE INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$ADDRESS','Image cache probe','Photo',${STAMP}000,0);" >/dev/null 2>&1
CID=$(app_sql "SELECT id FROM conversations WHERE address='$ADDRESS';")
app_sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri) VALUES($CID,'',${STAMP}000,0,'received','image','content://mms/part/$PART_ID');" >/dev/null 2>&1
if [ "$(app_sql "SELECT COUNT(*) FROM messages WHERE conversation_id=$CID AND media_type='image';")" = "1" ]; then
    pass 'the picture message is stored'
else
    fail 'the picture message is not stored'
    exit 1
fi

info "The first open reads the part from the provider and caches it"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell logcat -c >/dev/null 2>&1
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDRESS" >/dev/null 2>&1
if await_line "kind=mms part=$PART_ID cached=false"; then
    pass 'the first load reported cached=false'
else
    fail 'the first load did not go through the MMS cache fetcher'
fi
cached_file=$(adb_ shell "run-as '$PKG' stat -c %s cache/image_source/mms_part_$PART_ID 2>/dev/null" | tr -d '\r')
if [ -n "$cached_file" ] && [ "$cached_file" -gt 0 ] 2>/dev/null; then
    pass "the part was copied into the app cache ($cached_file bytes)"
else
    fail 'the part was not copied into the app cache'
fi

info "The second open is served from the cache"
cold_open_chat() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sleep 1
    adb_ logcat -b main -c >/dev/null 2>&1 || true
    adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDRESS" >/dev/null 2>&1
}
cold_open_chat
if ! await_line "kind=mms part=$PART_ID cached=true"; then
    # A slow force-stop can leave the previous process alive, and then Coil's
    # memory cache answers without touching the fetcher. One clean retry.
    cold_open_chat
    await_line "kind=mms part=$PART_ID cached=true"
fi
if log_image_fetch | grep -q "kind=mms part=$PART_ID cached=true"; then
    pass 'the second load reported cached=true'
else
    fail 'the second load still went to the provider'
fi

info "Avatars use the thumbnail stream and survive a restart"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell "run-as '$PKG' rm -rf cache/image_source/contact_*" >/dev/null 2>&1 || true
adb_ shell "run-as '$PKG' rm -f shared_prefs/messages_contact_photos.xml" >/dev/null 2>&1 || true
adb_ logcat -b main -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
sleep 4
if adb_ logcat -d -s ContactPhotos:D 2>/dev/null | grep -q "batch="; then
    pass 'the list resolved its avatars in one Contacts pass'
else
    fail 'the list did not run the avatar batch'
fi
dump_ui >/dev/null 2>&1 || true
tap_text "$START" >/dev/null 2>&1 || true
sleep 3
if await_line "kind=contact"; then
    pass 'contact avatars went through the thumbnail fetcher'
else
    fail 'no contact avatar went through the thumbnail fetcher'
fi
if [ "$(adb_ shell "run-as '$PKG' stat -c %s shared_prefs/messages_contact_photos.xml 2>/dev/null" | tr -d '\r')" -gt 0 ] 2>/dev/null; then
    pass 'the resolved photo URIs were persisted'
else
    fail 'the photo URI store was not written'
fi

info "The next cold start serves avatars from the disk cache"
cold_open_avatars() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sleep 1
    adb_ logcat -b main -c >/dev/null 2>&1 || true
    adb_ shell am start -n "$ACT" >/dev/null 2>&1
    sleep 4
    dump_ui >/dev/null 2>&1 || true
    tap_text "$START" >/dev/null 2>&1 || true
    sleep 3
}
cold_open_avatars
if ! await_line "kind=contact cached=true"; then
    cold_open_avatars
    await_line "kind=contact cached=true"
fi
if log_image_fetch | grep -q "kind=contact cached=true"; then
    pass 'contact avatars came from the disk cache after a restart'
else
    fail 'avatars still hit the provider after a restart'
fi

printf '\n--- %d passed, %d failed ---\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
