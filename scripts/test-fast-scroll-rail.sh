#!/usr/bin/env bash
# The animated fast-scroll rail on the inbox and chat screens.
#
# What it asserts:
#   * the rail is present on the right edge of a long inbox and reports its row
#     position through its content description,
#   * tapping and dragging the rail jumps the conversation list,
#   * the chat screen has the rail too, and scrubbing it releases bottom follow
#     so the thread stays where the user dragged it.
#
# Run on apksim (default, no emulator needed):
#   bash scripts/test-fast-scroll-rail.sh
# Run against a rooted emulator / adbd:
#   MODE=adb ANDROID_SERIAL=emulator-5558 bash scripts/test-fast-scroll-rail.sh
MODE="${MODE:-apksim}"
if [ "$MODE" = apksim ]; then
    export ADB="${ADB:-$(command -v adb || true)}"
    if [ -n "$ADB" ]; then
        serial=$("$ADB" devices 2>/dev/null | awk '$2=="device"{print $1; exit}')
        if [ -z "$serial" ]; then
            apksim adbd --port 5580 >/tmp/opencode/fast-scroll-rail-adbd.log 2>&1 &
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

MARK="RAIL$$"
PREFIX="+1555777$$"
INSTANCE="fast-scroll-rail-$$"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
THREAD_ADDR="${PREFIX}00"

if [ "$MODE" = apksim ]; then
    command -v apksim >/dev/null 2>&1 || { echo "apksim not found"; exit 2; }
    [ -f "$APK" ] || { echo "missing $APK (run ./gradlew assembleDebug)"; exit 2; }
    DATA_DIR="$(apksim path "$INSTANCE")/data/data/$PKG"
    DB_PATH="$DATA_DIR/databases/messages.db"
    tap()   { apksim input "$INSTANCE" tap "$1" "$2" >/dev/null; }
    swipe() { apksim input "$INSTANCE" swipe "$1" "$2" "$3" "$4" "${5:-350}" >/dev/null; }
    stop_app() { apksim ctl "$INSTANCE" quit >/dev/null 2>&1 || true; sleep 0.5; }
    launch_app() {
        apksim "$APK" --window --instance "$INSTANCE" >/tmp/opencode/fast-scroll-rail.log 2>&1 &
        for _ in $(seq 1 60); do
            apksim ctl "$INSTANCE" ping >/dev/null 2>&1 && return 0
            sleep 0.3
        done
        return 1
    }
    launch_thread() {
        apksim am --instance "$INSTANCE" start -n "$ACT" --es open_conversation_address "$THREAD_ADDR" >/dev/null 2>&1
    }
else
    dbq() { adb_su "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
    tap()   { adb_ shell input tap "$1" "$2" >/dev/null; }
    swipe() { adb_ shell input swipe "$1" "$2" "$3" "$4" "${5:-350}" >/dev/null; }
    stop_app() { adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true; }
    launch_app() { adb_ shell am start -W -n "$ACT" >/dev/null 2>&1; }
    launch_thread() {
        adb_ shell am start -n "$ACT" --es open_conversation_address "$THREAD_ADDR" >/dev/null 2>&1
    }
fi

dump() {
    rm -f "$TMP/ui.xml"
    if [ "$MODE" = apksim ]; then
        apksim ctl "$INSTANCE" dump-views > "$TMP/rail-views.json" || return 1
        python3 - "$TMP/rail-views.json" "$TMP/ui.xml" <<'PY'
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

tap_label() {
    local needle="$1" exact="${2:-0}"
    dump >/dev/null 2>&1 || return 1
    local xy
    xy=$(python3 - "$TMP/ui.xml" "$needle" "$exact" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
needle, exact = sys.argv[2], sys.argv[3] == "1"
best = None
for node in root.iter("node"):
    values = [node.get("content-desc") or "", node.get("text") or ""]
    if not any((v == needle) if exact else (needle in v) for v in values if v):
        continue
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds") or "")
    if not m:
        continue
    x1, y1, x2, y2 = map(int, m.groups())
    candidate = ((x1 + x2) // 2, (y1 + y2) // 2)
    if best is None or candidate[1] < best[1]:
        best = candidate
if best is not None:
    print(*best)
    raise SystemExit(0)
raise SystemExit(1)
PY
    ) || return 1
    tap $xy
}

rail_desc() {
    python3 - "$TMP/ui.xml" <<'PY'
import html, re, sys
xml = html.unescape(open(sys.argv[1], encoding='utf-8', errors='replace').read())
for m in re.finditer(r'content-desc="([^"]*,\s*\d+ of \d+)"', xml):
    print(m.group(1))
    sys.exit(0)
PY
}

rail_bounds() {
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8', errors='replace').read()
m = re.search(r'content-desc="[^"]*,\s*\d+ of \d+"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    print(' '.join(m.groups()))
PY
}

rail_pos() {
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys
m = re.search(r',\s*(\d+) of (\d+)', open(sys.argv[1], encoding='utf-8', errors='replace').read())
if m:
    print(m.group(1), m.group(2))
PY
}

rail_children() {
    python3 - "$TMP/ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for node in root.iter('node'):
    if re.search(r',\s*\d+ of \d+', node.get('content-desc') or ''):
        print(len(list(node.iter('node'))) - 1)
        sys.exit(0)
PY
}

seed() {
    NOW_MS=$(( $(date +%s) * 1000 ))
    if [ "$MODE" = apksim ]; then
        python3 - "$DB_PATH" "$PREFIX" "$MARK" "$NOW_MS" <<'PY'
import sqlite3, sys
path, prefix, mark, now = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
c = sqlite3.connect(path)
c.execute("DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address LIKE ?)", (prefix + '%',))
c.execute("DELETE FROM conversations WHERE address LIKE ?", (prefix + '%',))
values = []
for i in range(40):
    addr = '%s%02d' % (prefix, i)
    ts = now - i * 86400000
    values.append((addr, '%s %02d' % (mark, i), 'seed body %s %02d' % (mark, i), ts, 'personal'))
c.executemany("INSERT INTO conversations (address,name,snippet,timestamp,category) VALUES (?,?,?,?,?)", values)
cid = c.execute("SELECT id FROM conversations WHERE address=?", (prefix + '00',)).fetchone()[0]
msgs = [(cid, 'RailMsg %s %02d' % (mark, i), now - (39 - i) * 86400000, 1 if i % 2 else 0) for i in range(40)]
c.executemany("INSERT INTO messages (conversation_id,body,timestamp,is_me) VALUES (?,?,?,?)", msgs)
c.execute("UPDATE conversations SET snippet=? WHERE id=?", ('RailMsg %s 39' % mark, cid))
c.commit()
c.close()
PY
    else
        dbq "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address LIKE '$PREFIX%');" >/dev/null
        dbq "DELETE FROM conversations WHERE address LIKE '$PREFIX%';" >/dev/null
        values=""
        for i in $(seq 0 39); do
            addr="${PREFIX}$(printf '%02d' "$i")"
            ts=$((NOW_MS - i * 86400000))
            values="$values${values:+,}('$addr','$MARK $(printf '%02d' "$i")','seed body $MARK $i',$ts,0,0,0,'personal')"
        done
        dbq "INSERT INTO conversations (address,name,snippet,timestamp,archived,deleted_at,pinned,category) VALUES $values;" >/dev/null
        cid=$(dbq "SELECT id FROM conversations WHERE address='${PREFIX}00';")
        values=""
        for i in $(seq 0 39); do
            ts=$((NOW_MS - (39 - i) * 86400000))
            values="$values${values:+,}($cid,'RailMsg $MARK $(printf '%02d' "$i")',$ts,$((i % 2)))"
        done
        dbq "INSERT INTO messages (conversation_id,body,timestamp,is_me) VALUES $values;" >/dev/null
        dbq "UPDATE conversations SET snippet='RailMsg $MARK 39' WHERE id=$cid;" >/dev/null
    fi
}

cleanup() {
    if [ "$MODE" = apksim ]; then
        stop_app
        if [ -f "$DB_PATH" ]; then
            python3 - "$DB_PATH" "$PREFIX" <<'PY'
import sqlite3, sys
c = sqlite3.connect(sys.argv[1])
c.execute("DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address LIKE ?)", (sys.argv[2] + '%',))
c.execute("DELETE FROM conversations WHERE address LIKE ?", (sys.argv[2] + '%',))
c.commit()
c.close()
PY
        fi
        apksim reset "$INSTANCE" >/dev/null 2>&1 || true
        [ -n "${ADbd_PID:-}" ] && kill "$ADbd_PID" >/dev/null 2>&1 || true
    else
        stop_app
        dbq "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address LIKE '$PREFIX%');" >/dev/null
        dbq "DELETE FROM conversations WHERE address LIKE '$PREFIX%';" >/dev/null
    fi
}
trap cleanup EXIT

launch_app || { echo "could not start the app"; echo "  PASS=$PASS FAIL=$FAIL"; exit 1; }
for _ in $(seq 1 40); do
    if [ "$MODE" = apksim ]; then
        python3 - "$DB_PATH" <<'PY' >/dev/null 2>&1 && break
import sqlite3, sys
c = sqlite3.connect(sys.argv[1])
c.execute("SELECT 1 FROM messages LIMIT 1")
c.close()
PY
    else
        dbq "SELECT 1 FROM messages LIMIT 1;" >/dev/null 2>&1 && break
    fi
    sleep 0.25
done
stop_app
seed
launch_app || { echo "could not restart the app after seeding"; echo "  PASS=$PASS FAIL=$FAIL"; exit 1; }

if ! await_text "$MARK"; then
    bad "seeded conversations did not load"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
ok "seeded 40 conversations and a 40-message thread"

# --- Inbox ------------------------------------------------------------------
dump >/dev/null 2>&1 || true
desc=$(rail_desc)
if [ -n "$desc" ]; then
    ok "inbox rail reports its position: $desc"
else
    bad "inbox rail is missing or reports no position"
fi
read -r x1 y1 x2 y2 <<< "$(rail_bounds)"
idle_children=$(rail_children)
if [ "$idle_children" = "0" ]; then
    ok "idle rail draws no pill, bubble, or track line"
else
    bad "idle rail should be invisible (children=${idle_children:-none})"
fi
read -r x1 y1 x2 y2 <<< "$(rail_bounds)"
if [ -n "${x2:-}" ]; then
    width=$(if [ "$MODE" = apksim ]; then python3 -c "import json;print(json.load(open('$TMP/rail-views.json'))['display']['width'])"; else adb_ shell wm size | tr -d '\r' | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1/'; fi)
    off=$(( width - x2 ))
    if [ "$off" -le 8 ] && [ $(( x2 - x1 )) -ge 40 ]; then
        ok "inbox rail sits on the right edge (${x1},${y1})-[${x2},${y2}]"
    else
        bad "inbox rail is ${off}px from the right edge or too narrow ($x1..$x2)"
    fi
else
    bad "could not measure the inbox rail bounds"
fi

if [ -n "${width:-}" ] && [ -n "${y1:-}" ]; then
    back_y=$(( (y1 + y2) / 2 ))
    swipe $((width - 2)) "$back_y" $((width - 250)) "$back_y" 300
    sleep 1
    dump >/dev/null 2>&1 || true
    read -r pos total <<< "$(rail_pos)"
    if [ -n "${pos:-}" ] && [ "$pos" -le 1 ]; then
        ok "horizontal edge swipe does not scrub the rail or jump the list"
    else
        bad "horizontal edge swipe scrubbed the rail (row ${pos:-none})"
    fi
else
    bad "could not test horizontal edge swipe on the rail"
fi

if [ -n "${x1:-}" ]; then
    rx=$(( (x1 + x2) / 2 ))
    pos=0
    for _ in 1 2 3; do
        tap "$rx" $(( y1 + (y2 - y1) * 80 / 100 ))
        sleep 1
        dump >/dev/null 2>&1 || true
        read -r pos total <<< "$(rail_pos)"
        [ -n "${pos:-}" ] && [ "$pos" -ge 20 ] && break
    done
    if [ -n "${pos:-}" ] && [ "$pos" -ge 20 ]; then
        ok "tapping near the bottom of the rail jumps to row $pos of $total"
    else
        bad "tapping the rail did not jump down (row ${pos:-none})"
    fi
    swipe 540 1900 540 700 2500 &
    scroll_pid=$!
    sleep 0.5
    dump >/dev/null 2>&1 || true
    scroll_children=$(rail_children)
    wait "$scroll_pid" 2>/dev/null || true
    sleep 1.2
    swipe "$rx" $(( y1 + (y2 - y1) * 80 / 100 )) "$rx" $(( y1 - 50 )) 3000 &
    swipe_pid=$!
    sleep 0.5
    dump >/dev/null 2>&1 || true
    visible=$(rail_children)
    desc=$(rail_desc)
    wait "$swipe_pid" 2>/dev/null || true
    if [ -n "$scroll_children" ] && [ "$scroll_children" -ge 1 ] && [ "$scroll_children" -lt "$visible" ]; then
        ok "normal scrolling shows the slim pill only; dragging adds the date bubble ($scroll_children to $visible nodes)"
    else
        bad "date bubble should appear only while dragging the rail (normal=${scroll_children:-none}, dragging=${visible:-none})"
    fi
    case "$desc" in
        ,*|*:*) bad "rail label is blank or includes a clock time: ${desc:-none}" ;;
        *" of "*) ok "scrolling shows a date-only label: $desc" ;;
        *) bad "scrolling did not show a date-only label: ${desc:-none}" ;;
    esac
    sleep 1
    dump >/dev/null 2>&1 || true
    read -r pos total <<< "$(rail_pos)"
    if [ -n "${pos:-}" ] && [ "$pos" -le 1 ]; then
        ok "dragging the rail back to the top returns to row $pos"
    else
        bad "dragging the rail did not return to the top (row ${pos:-none})"
    fi
    sleep 0.5
    dump >/dev/null 2>&1 || true
    if [ "$(rail_children)" = "0" ]; then
        ok "pill and date bubble hide again after scrolling settles"
    else
        bad "rail stayed visible after the list settled"
    fi
else
    bad "skipped inbox scrubbing: no rail bounds"
fi

# --- Chat --------------------------------------------------------------------
launch_thread
if ! await_text "RailMsg $MARK 39"; then
    bad "seeded chat thread did not load"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
dump >/dev/null 2>&1 || true
desc=$(rail_desc)
case "$desc" in
    *:*|,*) bad "chat rail label is blank or includes a clock time: ${desc:-none}" ;;
    *"of 40"*) ok "chat rail reports its date-only position: $desc" ;;
    *) bad "chat rail is missing or does not report 40 rows: ${desc:-none}" ;;
esac
read -r x1 y1 x2 y2 <<< "$(rail_bounds)"
if [ -n "${x2:-}" ]; then
    rx=$(( (x1 + x2) / 2 ))
    tap "$rx" $(( y1 + 60 ))
    sleep 1.5
    dump >/dev/null 2>&1 || true
    read -r pos total <<< "$(rail_pos)"
    if [ -n "${pos:-}" ] && [ "$pos" -le 3 ] && grep -Fq "RailMsg $MARK 00" "$TMP/ui.xml"; then
        ok "scrubbing the chat rail to the top stays there (bottom follow released)"
    else
        bad "chat rail did not hold the top after scrubbing (row ${pos:-none})"
    fi
    swipe "$rx" $(( y1 + 120 )) "$rx" $(( y2 - 200 )) 400
    sleep 1
    dump >/dev/null 2>&1 || true
    read -r pos total <<< "$(rail_pos)"
    if [ -n "${pos:-}" ] && [ "$pos" -ge 10 ]; then
        ok "dragging the chat rail down reaches row $pos of $total"
    else
        bad "dragging the chat rail did not move through history (row ${pos:-none})"
    fi
else
    bad "could not measure the chat rail bounds"
fi

# --- Gallery -----------------------------------------------------------------
seed_gallery() {
    if [ "$MODE" = apksim ]; then
        python3 - "$DB_PATH" "$THREAD_ADDR" "$MARK" <<'PY'
import sqlite3, sys
path, addr, mark = sys.argv[1], sys.argv[2], sys.argv[3]
c = sqlite3.connect(path)
cid = c.execute("SELECT id FROM conversations WHERE address=?", (addr,)).fetchone()[0]
c.execute("DELETE FROM messages WHERE conversation_id=?", (cid,))
base = 1798406400000  # fixed day boundary base, midday local enough for grouping
rows = []
for kind_i, kind in enumerate(('image', 'video', 'audio')):
    for day in range(12):
        for n in range(4):
            i = kind_i * 1000 + day * 4 + n
            ts = base - day * 86400000 + n * 60000 + kind_i * 1000
            rows.append((cid, '', ts, 0, 'received', kind, 'content://mms/part/%d' % i, 'sms'))
c.executemany(
    "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) VALUES (?,?,?,?,?,?,?,?)",
    rows,
)
c.execute("UPDATE conversations SET snippet=? WHERE id=?", ('Media ' + mark, cid))
c.commit(); c.close()
PY
    else
        dbq "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$THREAD_ADDR');" >/dev/null
        kind_i=0
        for kind in image video audio; do
            for day in $(seq 0 11); do
                for n in $(seq 0 3); do
                    i=$((kind_i * 1000 + day * 4 + n))
                    ts=$((1798406400000 - day * 86400000 + n * 60000 + kind_i * 1000))
                    dbq "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport) SELECT id,'',$ts,0,'received','$kind','content://mms/part/$i','sms' FROM conversations WHERE address='$THREAD_ADDR';" >/dev/null
                done
            done
            kind_i=$((kind_i + 1))
        done
    fi
}

launch_thread
sleep 1
seed_gallery
launch_thread
sleep 1
if ! await_text "More options"; then
    bad "gallery: chat did not load after seeding media"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
tap_label "More options" 1 || true
sleep 0.6
if ! await_text "Details"; then
    bad "gallery: chat More options did not show Details"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
tap_label "Details" 1 || true
if ! await_text "Media"; then
    bad "gallery: contact details did not show the Media card"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi
tap_label "Media" 1 || true
if ! await_text "Photos"; then
    bad "gallery: Media browser did not open"
    echo; echo "  PASS=$PASS FAIL=$FAIL"; echo "=== FAILED ==="; exit 1
fi

gallery_tab_case() {
    local tab="$1"
    tap_label "$tab" 1 || true
    sleep 1.2
    dump >/dev/null 2>&1 || true
    local desc x1 y1 x2 y2 width off rx before pos total
    desc=$(rail_desc)
    case "$desc" in
        *" of "*) ok "gallery $tab tab rail reports its position: $desc" ;;
        *) bad "gallery $tab tab rail is missing or reports no position: ${desc:-none}"; return ;;
    esac
    read -r x1 y1 x2 y2 <<< "$(rail_bounds)"
    if [ -z "${x2:-}" ]; then
        bad "gallery $tab tab: could not measure rail bounds"
        return
    fi
    width=$(if [ "$MODE" = apksim ]; then python3 -c "import json;print(json.load(open('$TMP/rail-views.json'))['display']['width'])"; else adb_ shell wm size | tr -d '\r' | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1/'; fi)
    off=$(( width - x2 ))
    if [ "$off" -le 8 ] && [ $(( x2 - x1 )) -ge 40 ]; then
        ok "gallery $tab tab rail sits on the trailing edge (${x1},${y1})-[${x2},${y2}]"
    else
        bad "gallery $tab tab rail is ${off}px from the trailing edge or too narrow ($x1..$x2)"
    fi
    rx=$(( (x1 + x2) / 2 ))
    before=$(rail_pos | awk '{print $1}')
    tap "$rx" $(( y1 + (y2 - y1) * 80 / 100 ))
    sleep 1
    dump >/dev/null 2>&1 || true
    read -r pos total <<< "$(rail_pos)"
    if [ -n "${pos:-}" ] && [ "$pos" -gt "${before:-0}" ]; then
        ok "gallery $tab tab rail jumps from row $before to row $pos of $total"
    else
        bad "gallery $tab tab rail did not jump (before=${before:-none}, row ${pos:-none})"
    fi
}

for tab in Video Photos Audio; do
    gallery_tab_case "$tab"
done

echo
echo "  PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
