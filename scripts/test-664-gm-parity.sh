#!/usr/bin/env bash
# Issue #664: Google Messages parity.
#   1. A short chat stacks from the bottom, just above the composer, instead of
#      floating at the top of the transcript.
#   2. An empty inbox and an empty Archived folder explain themselves with a
#      prompt instead of painting a blank page.
#
# The empty-list checks use the inbox category chips: after every conversation
# is moved to Personal, the OTP tab is empty and must show the inbox prompt;
# the Archived folder is emptied too and gets its own prompt. The app database
# is backed up first and restored on exit.
#
# Run: scripts/test-664-gm-parity.sh
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
DB_DIR="databases/messages.db"
BACKUP="databases/gm664_backup.db"

backup_db() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG sh -c 'sqlite3 $DB_DIR \"PRAGMA wal_checkpoint(TRUNCATE);\" >/dev/null 2>&1; rm -f $BACKUP; cp $DB_DIR $BACKUP'" >/dev/null 2>&1 || true
    adb_ shell "run-as $PKG ls $BACKUP" >/dev/null 2>&1
}

restore_db() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ "${BACKED_UP:-0}" = "1" ]; then
        adb_ shell "run-as $PKG sh -c 'rm -f $DB_DIR-wal $DB_DIR-shm; [ -f $BACKUP ] && cp $BACKUP $DB_DIR; rm -f $BACKUP'" >/dev/null 2>&1 || true
    fi
}

must_dump() {
    rm -f "$TMP/ui.xml" "$TMP/ui.decoded.xml"
    dump_ui >/dev/null 2>&1 || true
    if [ ! -s "$TMP/ui.xml" ]; then
        bad "uiautomator dump failed"
        echo ""
        echo "=== Results: $PASS passed, $FAIL failed ==="
        exit 1
    fi
}

TAG="gm664$(date +%s)$$"
NUM="+1555664${TAG: -4}"
NAME="GM parity $TAG"
BODY="bottom anchor $TAG"
TS=$(( $(date +%s) * 1000 ))

cleanup() {
    restore_db
}
trap cleanup EXIT

info "Back up the app database"
for p in READ_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done
if backup_db; then
    BACKED_UP=1
    ok "database backed up"
else
    bad "could not back up databases/messages.db"
    echo ""
    echo "=== Results: $PASS passed, $FAIL failed ==="
    exit 1
fi

info "Seed a one-message chat"
sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,archived,deleted_at,pinned,category) VALUES('$NUM','$NAME','$BODY',$TS,0,0,0,0,0,'personal');" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
if [ -z "$CID" ]; then
    bad "could not seed the conversation row"
    echo ""
    echo "=== Results: $PASS passed, $FAIL failed ==="
    exit 1
fi
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,transport) VALUES($CID,'$BODY',$TS,0,'received','text','sms');" >/dev/null 2>&1
ok "seeded one-message chat ($NUM)"

info "Open the chat: the bubble must sit at the bottom above the composer"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -W -n "$ACT" >/dev/null 2>&1
if ! wait_for_text "$BODY" 30; then
    bad "the seeded chat never appeared in the inbox"
else
    ok "seeded chat is listed"
fi
if tap_contains "$BODY" >/dev/null 2>&1; then
    sleep 2
else
    bad "could not tap the seeded chat row"
fi
if ! wait_for_text "$BODY" 10; then
    bad "the seeded message never appeared in the chat"
else
    ok "seeded message is on screen"
fi
must_dump
SCREEN_H=$(adb_ shell wm size | tr -d '\r' | sed -E 's/.*: [0-9]+x([0-9]+)/\1/')
POS=$(python3 - "$TMP/ui.decoded.xml" "$BODY" "${SCREEN_H:-2340}" <<'PY'
import re, sys, html
path, body, height = sys.argv[1], sys.argv[2], int(sys.argv[3])
xml = open(path, encoding="utf-8", errors="replace").read()
body_top = body_bottom = None
composer_top = None
for tag in re.findall(r'<node[^>]*>', xml):
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not b:
        continue
    y1, y2 = int(b.group(2)), int(b.group(4))
    t = re.search(r'text="([^"]*)"', tag)
    if t and html.unescape(t.group(1)) == body:
        body_top, body_bottom = y1, y2
    if 'class="android.widget.EditText"' in tag:
        composer_top = y1
if body_top is None or composer_top is None:
    print("MISSING", body_top or -1, body_bottom or -1, composer_top or -1, height)
else:
    print("OK", body_top, body_bottom, composer_top, height)
PY
)
set -- $POS
if [ "$1" != "OK" ]; then
    bad "could not measure the bubble and composer ($POS)"
else
    MT=$2; MB=$3; CT=$4; H=$5
    echo "  bubble=$MT..$MB composerTop=$CT screenHeight=$H"
    if [ "$MT" -gt $(( H / 2 )) ]; then
        ok "bubble sits in the bottom half of the transcript"
    else
        bad "bubble floated at the top (top=$MT, half=$(( H / 2 )))"
    fi
    if [ "$MB" -lt "$CT" ] && [ $(( CT - MB )) -le 450 ]; then
        ok "bubble sits just above the composer ($(( CT - MB ))px gap)"
    else
        bad "bubble is not anchored above the composer (gap=$(( CT - MB ))px)"
    fi
fi

info "Seed empty archive and empty OTP tab"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
sql "UPDATE conversations SET category='personal', archived=0;" >/dev/null 2>&1
adb_ shell am start -W -n "$ACT" >/dev/null 2>&1
if ! wait_for_text "$BODY" 20; then
    bad "the inbox never listed the seeded chat after relaunch"
fi

info "Reveal the category chips and open the empty OTP tab"
for _ in 1 2 3; do
    adb_ shell input swipe 540 700 540 1500 300 >/dev/null 2>&1
    sleep 1
done
must_dump
tap_chip() {
    local label="$1" xy attempt
    for attempt in 1 2 3; do
        must_dump
        xy=$(python3 - "$TMP/ui.decoded.xml" "$label" <<'PY'
import re, sys, html
xml = open(sys.argv[1], encoding="utf-8").read()
want = sys.argv[2]
for tag in re.findall(r'<node[^>]*>', xml):
    t = re.search(r'text="([^"]*)"', tag)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not (t and b) or html.unescape(t.group(1)) != want:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if y1 < 500:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
        [ -z "$xy" ] && { sleep 1; continue; }
        adb_ shell input tap $xy >/dev/null 2>&1
        sleep 2
        return 0
    done
    return 1
}
if tap_chip "OTP"; then
    PROMPT=$(res_string conversations_empty)
    if [ -n "$PROMPT" ] && wait_for_text "$PROMPT" 8; then
        ok "empty OTP tab shows the inbox prompt"
    else
        bad "empty OTP tab did not show the inbox prompt ('$PROMPT')"
    fi
else
    bad "could not tap the OTP chip"
fi

info "Open the empty Archived folder"
if tap_chip "All"; then
    sleep 1
    if tap_text "Archived" >/dev/null 2>&1; then
        ARCH_PROMPT=$(res_string conversations_archived_empty)
        if [ -n "$ARCH_PROMPT" ] && wait_for_text "$ARCH_PROMPT" 8; then
            ok "empty Archived folder shows its prompt"
        else
            bad "empty Archived folder did not show its prompt ('$ARCH_PROMPT')"
        fi
    else
        bad "could not tap the Archived header button"
    fi
else
    bad "could not return to All before opening Archived"
fi

echo ""
echo "=== Results: $PASS passed, $FAIL failed ==="
exit $((FAIL > 0))
