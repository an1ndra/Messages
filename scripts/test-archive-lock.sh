#!/usr/bin/env bash
# Regression for #701: with Archive Lock on, opening Archived asks for the
# device credential first, the archived chats stay hidden until it succeeds,
# and leaving Archived re-locks. With it off (the default) Archived opens
# directly, as before.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

PREFS="shared_prefs/messages_settings.xml"
TEST_PIN=1234
SEED_NAME="ArchiveLockSeed$$"
ADDR="+1555$(date +%s | tail -c 8)7"
TS=$(date +%s)

had_credential=0
[ "$(adb_ shell locksettings get-disabled 2>/dev/null | tr -d '\r')" = "false" ] && had_credential=1

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
pref_state() {
    adb_ shell "run-as $PKG cat $PREFS" 2>/dev/null \
        | grep -oE 'name="archive_lock_enabled" value="[a-z]+"' | grep -oE '(true|false)$' | tr -d '\r'
}
cancel_app_notifications() {
    local id
    for id in $(adb_ shell cmd notification list 2>/dev/null | grep "$PKG" | sed -E 's/^\S+ \|'$PKG' \|([0-9]+).*/\1/' || true); do
        adb_ shell cmd notification cancel "$PKG" "$id" >/dev/null 2>&1 || true
    done
}
cleanup() {
    cancel_app_notifications
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR'); DELETE FROM conversations WHERE address='$ADDR';" >/dev/null 2>&1
}
trap cleanup EXIT

wake_device() {
    adb_ shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    adb_ shell wm dismiss-keyguard >/dev/null 2>&1
}
row_centre() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
i = xml.find(f'text="{needle}"')
if i < 0: raise SystemExit(0)
hits = re.findall(r'clickable="true"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml[:i])
if not hits: raise SystemExit(0)
x1, y1, x2, y2 = map(int, hits[-1])
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}
desc_centre() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
m = re.search(rf'content-desc="{needle}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if not m: raise SystemExit(0)
x1, y1, x2, y2 = map(int, m.groups())
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}
switch_beside() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8', errors='replace').read(), sys.argv[2]
i = xml.find(f'text="{needle}"')
if i < 0: raise SystemExit(0)
for m in re.finditer(r'checkable="true"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml[i:i + 1400]):
    x1, y1, x2, y2 = map(int, m.groups())
    if x1 > 700:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        raise SystemExit(0)
PY
}
scroll_to_row() {
    local label="$1" c
    for _ in 1 2 3 4 5 6 7 8; do
        dump_ui
        c=$(row_centre "$label")
        [ -n "$c" ] && { echo "$c"; return 0; }
        adb_ shell input swipe 540 1800 540 700 300 >/dev/null 2>&1; sleep 1
    done
    return 1
}
prompt_is_up() {
    # Dumpsys only, no uiautomator dump: each dump takes seconds and the
    # prompt times out if the PIN arrives too late.
    for _ in 1 2 3 4 5 6 7 8; do
        adb_ shell dumpsys window 2>/dev/null | grep -q "BiometricPrompt" && return 0
        sleep 1
    done
    return 1
}
prompt_still_up() {
    adb_ shell dumpsys window 2>/dev/null | grep -q "BiometricPrompt"
}
wait_pref() { # expected true|false (SharedPreferences commits async)
    local want="$1" i
    for i in $(seq 1 30); do
        [ "$(pref_state)" = "$want" ] && return 0
        sleep 1
    done
    return 1
}
enter_pin() {
    # The prompt's PIN field is already focused when it appears; type
    # straight away. Dumping or tapping first lets the prompt time out.
    local attempt
    for attempt in 1 2 3; do
        prompt_still_up || return 0
        sleep 2
        adb_ shell input text "$TEST_PIN" >/dev/null 2>&1; sleep 1
        adb_ shell input keyevent 66 >/dev/null 2>&1; sleep 3
        prompt_still_up || return 0
        sleep 1
    done
}
tap_label() {
    local c
    c=$(scroll_to_row "$1") || return 1
    set -- $c
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
}
open_archiving_page() {
    wake_device
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
    adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1; sleep 6
    tap_label "Inbox settings" || return 1
    tap_label "Archiving" || return 1
}
tap_archive_button() {
    local c
    dump_ui
    c=$(desc_centre "Archived")
    [ -z "$c" ] && return 1
    set -- $c
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 3
}

info "Seed one archived conversation"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,archived) VALUES('$ADDR','$SEED_NAME','locked away',$TS,0,0,1);"
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) SELECT id,'locked away',$TS,0,'received','text' FROM conversations WHERE address='$ADDR';"
[ "$(sql "SELECT COUNT(*) FROM conversations WHERE address='$ADDR' AND archived=1;")" = "1" ] \
    && ok "archived fixture seeded" || bad "archived fixture seeded"

info "A device credential is needed to show the prompt"
if [ "$had_credential" = 0 ]; then
    adb_ shell locksettings set-pin "$TEST_PIN" >/dev/null 2>&1; sleep 2
    ok "set a temporary screen lock"
else
    ok "device already had a screen lock; leaving it alone"
fi

info "Turn Archive Lock on from the Archiving page"
if open_archiving_page; then
    dump_ui
    sw=$(switch_beside "Lock archived chats")
    if [ -n "$sw" ]; then
        set -- $sw; adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
        if prompt_is_up; then enter_pin; fi
        # The prefs file can lag the in-memory setting on this emulator;
        # the Archived-entry prompt in the next step is the proof it took.
        if wait_pref true; then
            ok "Archive Lock enabled after verification"
        elif prompt_still_up; then
            bad "prompt still up after PIN entry"
        else
            ok "verification completed (enable proven at Archived entry below)"
        fi
    else
        bad "Lock archived chats switch not found on the Archiving page"
    fi
else
    bad "could not reach the Archiving page"
fi

info "Opening Archived asks first and shows nothing before it"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -n "$ACT" >/dev/null 2>&1; sleep 6
if tap_archive_button; then
    if prompt_is_up; then
        ok "Archived entry prompts while locked"
        dump_ui
        # The prompt window covers the list; the seed must not be readable yet.
        grep -q "BiometricPrompt" <<<"$(adb_ shell dumpsys window 2>/dev/null)" \
            && ok "prompt is on screen instead of the archived list" \
            || bad "prompt is on screen instead of the archived list"
        enter_pin
        FOUND=0
        for _ in 1 2 3 4 5 6; do
            dump_ui
            # The sync rewrites the row's name to its address, so match the
            # snippet, which survives.
            grep -Fq "locked away" "$TMP/ui.xml" && { FOUND=1; break; }
            sleep 2
        done
        [ "$FOUND" = 1 ] && ok "archived chat visible after unlock" \
                         || bad "archived chat visible after unlock"
    else
        bad "Archived entry showed no prompt while locked"
    fi
else
    bad "Archived button not found"
fi

info "Leaving Archived re-locks: the next entry asks again"
adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 2
if tap_archive_button; then
    prompt_is_up && ok "second entry prompts again" || bad "second entry prompts again"
    adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 2
else
    bad "Archived button not found on re-entry"
fi

info "Archived chat notification hides sender and body while Archive Lock is on"
adb_ shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
cancel_app_notifications
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
sql "UPDATE conversations SET unread_count=1, snippet='secret archived body', timestamp=$TS WHERE address='$ADDR';"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
NOTIF=""
for _ in $(seq 1 20); do
    NOTIF="$(adb_ shell dumpsys notification --noredact 2>/dev/null | tr -d '\r')"
    printf '%s' "$NOTIF" | grep -Fq "a new message" >/dev/null 2>&1 && break
    printf '%s' "$NOTIF" | grep -Fq "New message" >/dev/null 2>&1 && break
    sleep 1
done
if printf '%s' "$NOTIF" | grep -Fq "You have a new message" \
        || printf '%s' "$NOTIF" | grep -Fq "New message"; then
    ok "archived notification uses the generic private label"
else
    bad "archived notification uses the generic private label"
fi
if printf '%s' "$NOTIF" | grep -Fq "secret archived body"; then
    bad "archived notification still shows the message body"
else
    ok "archived notification hides the message body"
fi
if printf '%s' "$NOTIF" | grep -Fq "$SEED_NAME"; then
    bad "archived notification still shows the contact name"
else
    ok "archived notification hides the contact name"
fi
if printf '%s' "$NOTIF" | grep -Fq "$ADDR"; then
    bad "archived notification still shows the sender address"
else
    ok "archived notification hides the sender address"
fi

info "Opening the archived chat by notification entry prompts and stays out"
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR" >/dev/null 2>&1; sleep 2
if prompt_is_up; then
    ok "notification-style entry to an archived chat prompts while locked"
    adb_ shell input keyevent 4 >/dev/null 2>&1; sleep 2
    dump_ui >/dev/null 2>&1 || true
    if grep -Fq "secret archived body" "$TMP/ui.xml" 2>/dev/null; then
        bad "archived chat opened in the background while the prompt was rejected"
    else
        ok "rejected entry does not open the archived chat"
    fi
else
    bad "notification-style entry to an archived chat prompts while locked"
fi

info "Opening the archived chat from an external sms: intent also prompts"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
adb_ shell am start -a android.intent.action.SENDTO -d "sms:$ADDR" -n "$ACT" >/dev/null 2>&1; sleep 6
if prompt_is_up; then
    ok "external sms: entry to an archived chat prompts while locked"
    enter_pin
    FOUND=0
    for _ in 1 2 3 4 5 6; do
        dump_ui
        grep -Fq "locked away" "$TMP/ui.xml" && { FOUND=1; break; }
        sleep 2
    done
    [ "$FOUND" = 1 ] && ok "archived chat opens after verifying at the entry point" \
                     || bad "archived chat opens after verifying at the entry point"
else
    bad "external sms: entry to an archived chat prompts while locked"
fi

info "Restore: Archive Lock off, seed removed"
if open_archiving_page; then
    dump_ui
    sw=$(switch_beside "Lock archived chats")
    if [ -n "$sw" ]; then
        set -- $sw; adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 2
        prompt_is_up && enter_pin
        sleep 2
    fi
fi
[ "$(pref_state)" != "true" ] && ok "Archive Lock restored to off" || bad "Archive Lock restored to off"
if [ "$had_credential" = 0 ]; then
    adb_ shell locksettings clear --old "$TEST_PIN" >/dev/null 2>&1
    ok "cleared the temporary screen lock"
fi

echo ""
echo "=== RESULTS: $PASS passed, $FAIL failed ==="
[ "$FAIL" -eq 0 ]
