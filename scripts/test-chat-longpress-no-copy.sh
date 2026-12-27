#!/usr/bin/env bash
# Chat bubbles must not start inline text selection on long press; long press
# selects the message through the app toolbar instead. The scroll-to-latest
# button stays present and is drawn without a shadow.
#
# Run on apksim (default):
#   bash scripts/test-chat-longpress-no-copy.sh
# Run against a rooted emulator:
#   MODE=adb ANDROID_SERIAL=emulator-5558 ADB=/usr/bin/adb bash scripts/test-chat-longpress-no-copy.sh
MODE="${MODE:-apksim}"
if [ "$MODE" = apksim ]; then
    export ADB="${ADB:-$(command -v adb || true)}"
    if [ -n "$ADB" ]; then
        serial=$("$ADB" devices 2>/dev/null | awk '$2=="device"{print $1; exit}')
        if [ -z "$serial" ]; then
            apksim adbd --port 5580 >/tmp/opencode/chat-nocopy-adbd.log 2>&1 &
            ADbd_PID=$!
            sleep 2
            serial="127.0.0.1:5580"
        fi
        export ANDROID_SERIAL="$serial"
    fi
fi
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

MARK="seltest"
BODY="selection probe message"
PREFIX="+1555666$(printf '%04d' $(( $$ % 10000 )))"
ADDRESS="$PREFIX"
INSTANCE="chat-nocopy-$$"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
CANCEL=$(res_string icon_cancel_selection)
LATEST=$(res_string chat_scroll_to_latest)

if [ "$MODE" = apksim ]; then
    command -v apksim >/dev/null 2>&1 || { echo "apksim not found"; exit 2; }
    [ -f "$APK" ] || { echo "missing $APK (run ./gradlew assembleDebug)"; exit 2; }
    DATA_DIR="$(apksim path "$INSTANCE")/data/data/$PKG"
    DB_PATH="$DATA_DIR/databases/messages.db"
    tap()   { apksim input "$INSTANCE" tap "$1" "$2" >/dev/null; }
    swipe() { apksim input "$INSTANCE" swipe "$1" "$2" "$3" "$4" "${5:-350}" >/dev/null; }
    long_press() { apksim input "$INSTANCE" swipe "$1" "$2" "$1" "$2" 1200 >/dev/null; }
    back()  { apksim ctl "$INSTANCE" back >/dev/null 2>&1 || true; }
    stop_app() { apksim ctl "$INSTANCE" quit >/dev/null 2>&1 || true; sleep 0.5; }
    launch_app() {
        apksim "$APK" --window --instance "$INSTANCE" >/tmp/opencode/chat-nocopy.log 2>&1 &
        for _ in $(seq 1 60); do
            apksim ctl "$INSTANCE" ping >/dev/null 2>&1 && return 0
            sleep 0.3
        done
        return 1
    }
    launch_thread() {
        apksim am --instance "$INSTANCE" start -n "$ACT" --es open_conversation_address "$ADDRESS" >/dev/null 2>&1
    }
else
    dbq() { adb_su "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
    tap()   { adb_ shell input tap "$1" "$2" >/dev/null; }
    swipe() { adb_ shell input swipe "$1" "$2" "$3" "$4" "${5:-350}" >/dev/null; }
    long_press() { adb_ shell input swipe "$1" "$2" "$1" "$2" 1200 >/dev/null; }
    back()  { adb_ shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true; }
    stop_app() { adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true; }
    launch_app() { adb_ shell am start -W -n "$ACT" >/dev/null 2>&1; }
    launch_thread() {
        adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDRESS" >/dev/null 2>&1
    }
fi

dump() {
    rm -f "$TMP/ui.xml"
    if [ "$MODE" = apksim ]; then
        apksim ctl "$INSTANCE" dump-views > "$TMP/chat-views.json" || return 1
        python3 - "$TMP/chat-views.json" "$TMP/ui.xml" <<'PY'
import html, json, sys
d = json.load(open(sys.argv[1]))
out = ['<hierarchy>']
def walk(n):
    if isinstance(n, dict):
        desc = html.escape(str(n.get('desc') or ''), quote=True)
        text = html.escape(str(n.get('text') or ''), quote=True)
        b = n.get('bounds')
        bounds = ''
        if isinstance(b, list) and len(b) == 4:
            bounds = ' bounds="[%d,%d][%d,%d]"' % tuple(b)
        out.append('<node content-desc="%s" text="%s"%s>' % (desc, text, bounds))
        for v in n.values():
            walk(v)
        out.append('</node>')
    elif isinstance(n, list):
        for v in n:
            walk(v)
walk(d)
out.append('</hierarchy>')
open(sys.argv[2], 'w').write('\n'.join(out))
PY
    else
        dump_ui
    fi
    [ -s "$TMP/ui.xml" ]
}

await_text() {
    local needle="$1" tries="${2:-20}"
    for _ in $(seq 1 "$tries"); do
        dump >/dev/null 2>&1 || true
        if grep -Fq "$needle" "$TMP/ui.xml" 2>/dev/null; then return 0; fi
        sleep 0.4
    done
    return 1
}

node_center() {
    python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8', errors='replace').read()
needle = sys.argv[2]
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    if needle not in tag:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if x2 > x1 and y2 > y1:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)
PY
}

seed() {
    NOW_MS=$(( $(date +%s) * 1000 ))
    if [ "$MODE" = apksim ]; then
        python3 - "$DB_PATH" "$ADDRESS" "$MARK" "$BODY" "$NOW_MS" <<'PY'
import sqlite3, sys
path, addr, mark, body, now = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
c = sqlite3.connect(path)
c.execute("DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address=?)", (addr,))
c.execute("DELETE FROM conversations WHERE address=?", (addr,))
c.execute(
    "INSERT INTO conversations (address,name,snippet,timestamp,category) VALUES (?,?,?,?,?)",
    (addr, mark, body, now, "personal"),
)
cid = c.execute("SELECT id FROM conversations WHERE address=?", (addr,)).fetchone()[0]
for i in range(30):
    c.execute(
        "INSERT INTO messages (conversation_id,body,timestamp,is_me) VALUES (?,?,?,?)",
        (cid, body, now - (29 - i) * 60000, i % 2),
    )
c.commit()
c.close()
PY
    else
        dbq "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS');" >/dev/null
        dbq "DELETE FROM conversations WHERE address='$ADDRESS';" >/dev/null
        dbq "INSERT INTO conversations (address,name,snippet,timestamp,archived,deleted_at,pinned,category) VALUES ('$ADDRESS','$MARK','$BODY',$NOW_MS,0,0,0,'personal');" >/dev/null
        cid=$(dbq "SELECT id FROM conversations WHERE address='$ADDRESS';")
        values=""
        for i in $(seq 0 29); do
            ts=$((NOW_MS - (29 - i) * 60000))
            values="$values${values:+,}($cid,'$BODY',$ts,$((i % 2)))"
        done
        dbq "INSERT INTO messages (conversation_id,body,timestamp,is_me) VALUES $values;" >/dev/null
    fi
}

cleanup() {
    if [ "$MODE" = apksim ]; then
        stop_app
        if [ -f "$DB_PATH" ]; then
            python3 - "$DB_PATH" "$ADDRESS" <<'PY'
import sqlite3, sys
c = sqlite3.connect(sys.argv[1])
c.execute("DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address=?)", (sys.argv[2],))
c.execute("DELETE FROM conversations WHERE address=?", (sys.argv[2],))
c.commit()
c.close()
PY
        fi
        apksim reset "$INSTANCE" >/dev/null 2>&1 || true
        [ -n "${ADbd_PID:-}" ] && kill "$ADbd_PID" >/dev/null 2>&1 || true
    else
        stop_app
        dbq "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDRESS');" >/dev/null
        dbq "DELETE FROM conversations WHERE address='$ADDRESS';" >/dev/null
    fi
}
trap cleanup EXIT

launch_app || { echo "could not start the app"; echo "  PASS=$PASS FAIL=$FAIL"; exit 1; }
sleep 2
stop_app
seed
launch_app || { echo "could not restart the app after seeding"; echo "  PASS=$PASS FAIL=$FAIL"; exit 1; }
launch_thread
if ! await_text "$BODY"; then
    bad "seeded message did not open"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
ok "opened seeded chat message"

dump >/dev/null 2>&1 || true
center=$(node_center "$BODY" || true)
if [ -z "$center" ]; then
    bad "could not locate the message bubble"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
cx=${center% *}; cy=${center#* }
long_press "$cx" "$cy"
sleep 1
dump >/dev/null 2>&1 || true
if grep -Fq "$CANCEL" "$TMP/ui.xml" 2>/dev/null; then
    ok "long press selects the message in the app toolbar"
else
    bad "long press did not enter message selection (copy-likely selection still active)"
fi
if grep -Fq 'text="Copy"' "$TMP/ui.xml" || grep -Fq 'text="Select all"' "$TMP/ui.xml"; then
    bad "Android text selection toolbar is still offered"
else
    ok "no text-selection Copy/Select all toolbar is offered"
fi

back
sleep 0.6
swipe 540 600 540 1900 700
sleep 1.2
dump >/dev/null 2>&1 || true
if grep -Fq "$LATEST" "$TMP/ui.xml" 2>/dev/null; then
    ok "scroll-to-latest action is present after scrolling into history"
else
    bad "scroll-to-latest action is missing after scrolling up"
fi

echo
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
