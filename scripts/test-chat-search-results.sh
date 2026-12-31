#!/usr/bin/env bash
# In-chat search results mode must stay on the tapped result, show the GM-style
# "N/M results found" bar with previous/next arrows, and highlight every match
# in the chat bubbles. Search result cards also show links as a title, domain
# and circular link icon.
#
# Driven through apksim so the selection happens within the follow window after
# the chat opens. A pre-fix APK snaps back to the bottom, has no result bar and
# marks no bubbles as search results.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()  { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

INSTANCE="${APKSIM_INSTANCE:-chat-search-results}"
APK="${APK:-$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk}"
STAMP=$(date +%s)
KW="seamjump$STAMP"
NUM="+1555778$(printf '%04d' $((STAMP % 10000)))"
MSG_HIT="first $KW hit lives here"
MSG_HIT2="second $KW hit midway"
TAIL="newest tail marker $STAMP"
LINK_URL="https://kotk.example/KOTAKD/HURIEI"
LINK_DOMAIN="kotk.example"
HOST_DB="$(apksim path "$INSTANCE" 2>/dev/null)/data/data/$PKG/databases/messages.db"
VIEW_DUMP="$TMP/chat-search-results-views.json"
RUN_LOG="$TMP/chat-search-results-run.log"

sql() {
    python3 - "$HOST_DB" "$1" <<'PY'
import sqlite3, sys
con = sqlite3.connect(sys.argv[1])
cur = con.cursor()
cur.execute(sys.argv[2])
if cur.description:
    for row in cur.fetchall():
        print("\t".join("" if v is None else str(v) for v in row))
con.commit()
con.close()
PY
}

cleanup() {
    apksim ctl "$INSTANCE" quit >/dev/null 2>&1 || true
    if [ -f "$HOST_DB" ]; then
        sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
        sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
        sql "DELETE FROM participants WHERE normalized_destination='$NUM';" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

wait_ping() {
    local i
    for i in $(seq 1 100); do
        apksim ctl "$INSTANCE" ping >/dev/null 2>&1 && return 0
        sleep 0.2
    done
    return 1
}

launch() {
    (apksim "$APK" --window --instance "$INSTANCE" "$@" >"$RUN_LOG" 2>&1 &)
    wait_ping
}

dump_views() {
    apksim ctl "$INSTANCE" dump-views >"$VIEW_DUMP" 2>/dev/null || return 1
    [ -s "$VIEW_DUMP" ]
}

view_has() {
    dump_views || return 1
    python3 - "$VIEW_DUMP" "$1" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1], encoding="utf-8", errors="replace"))
except Exception:
    raise SystemExit(1)
want = sys.argv[2]
def walk(n):
    if isinstance(n, dict):
        if n.get("visibility") in (None, "VISIBLE") and n.get("shown") is not False:
            t = n.get("text") or n.get("desc") or ""
            if want in t:
                return True
        for c in n.get("children") or []:
            if walk(c):
                return True
    return False
for w in d.get("windows") or []:
    r = w.get("root")
    if r and walk(r):
        raise SystemExit(0)
raise SystemExit(1)
PY
}

view_has_exact() {
    dump_views || return 1
    python3 - "$VIEW_DUMP" "$1" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1], encoding="utf-8", errors="replace"))
except Exception:
    raise SystemExit(1)
want = sys.argv[2]
def walk(n):
    if isinstance(n, dict):
        if n.get("visibility") in (None, "VISIBLE") and n.get("shown") is not False:
            if (n.get("text") or n.get("desc") or "") == want:
                return True
        for c in n.get("children") or []:
            if walk(c):
                return True
    return False
for w in d.get("windows") or []:
    r = w.get("root")
    if r and walk(r):
        raise SystemExit(0)
raise SystemExit(1)
PY
}

view_text_has_desc() {
    dump_views || return 1
    python3 - "$VIEW_DUMP" "$1" "$2" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1], encoding="utf-8", errors="replace"))
except Exception:
    raise SystemExit(1)
want_text, want_desc = sys.argv[2], sys.argv[3]
def walk(n):
    if isinstance(n, dict):
        if n.get("visibility") in (None, "VISIBLE") and n.get("shown") is not False:
            if want_text in (n.get("text") or "") and want_desc in (n.get("desc") or ""):
                return True
        for c in n.get("children") or []:
            if walk(c):
                return True
    return False
for w in d.get("windows") or []:
    r = w.get("root")
    if r and walk(r):
        raise SystemExit(0)
raise SystemExit(1)
PY
}

view_center() {
    local query="$1" exact="${2:-1}"
    dump_views || return 1
    python3 - "$VIEW_DUMP" "$query" "$exact" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1], encoding="utf-8", errors="replace"))
except Exception:
    raise SystemExit(1)
query, exact = sys.argv[2], sys.argv[3] == "1"
def candidates():
    def walk(n):
        if isinstance(n, dict):
            if n.get("visibility") in (None, "VISIBLE") and n.get("shown") is not False:
                t = n.get("text") or n.get("desc") or ""
                b = n.get("bounds")
                if isinstance(b, list) and len(b) == 4:
                    yield t, b
            for c in n.get("children") or []:
                yield from walk(c)
    for w in d.get("windows") or []:
        r = w.get("root")
        if r:
            yield from walk(r)
items = list(candidates())
for t, b in items:
    if t == query:
        print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
        raise SystemExit(0)
if not exact:
    for t, b in items:
        if query in t:
            print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
            raise SystemExit(0)
raise SystemExit(1)
PY
}

tap_view() {
    local query="$1" exact="${2:-1}" c x y
    c=$(view_center "$query" "$exact") || return 1
    read -r x y <<<"$c"
    apksim input "$INSTANCE" tap "$x" "$y" >/dev/null 2>&1
}

wait_view() {
    local text="$1" tries="${2:-15}" i
    for i in $(seq 1 "$tries"); do
        view_has "$text" && return 0
        sleep 0.2
    done
    return 1
}

wait_search_screen() {
    local i
    for i in $(seq 1 15); do
        if view_has "Search conversation" || view_has "Search in chat"; then
            return 0
        fi
        sleep 0.2
    done
    return 1
}

visible_fillers() {
    dump_views || return 1
    python3 - "$VIEW_DUMP" <<'PY'
import json, re, sys
try:
    d = json.load(open(sys.argv[1], encoding="utf-8", errors="replace"))
except Exception:
    raise SystemExit(1)
out = []
def walk(n):
    if isinstance(n, dict):
        if n.get("visibility") in (None, "VISIBLE") and n.get("shown") is not False:
            m = re.fullmatch(r"filler-(\d+)", n.get("text") or "")
            if m:
                out.append(int(m.group(1)))
        for c in n.get("children") or []:
            walk(c)
for w in d.get("windows") or []:
    if w.get("root"):
        walk(w["root"])
print(" ".join(str(i) for i in sorted(set(out))))
PY
}

info "0. create a fresh app database and seed a 60-message thread"
apksim ctl "$INSTANCE" quit >/dev/null 2>&1 || true
sleep 0.5
if ! launch --fresh; then bad "could not start app instance $INSTANCE"; exit 1; fi
apksim ctl "$INSTANCE" quit >/dev/null 2>&1 || true
sleep 0.5
if [ ! -f "$HOST_DB" ]; then bad "app database was not created at $HOST_DB"; exit 1; fi

python3 - "$HOST_DB" "$NUM" "$KW" "$TAIL" "$LINK_URL" <<'PY'
import sqlite3, sys
db, num, kw, tail, link = sys.argv[1:6]
ts = 1796000000000
con = sqlite3.connect(db)
cur = con.cursor()
cur.execute(
    "INSERT INTO conversations(address,name,snippet,timestamp,last_is_me) VALUES(?,?,?,?,0)",
    (num, "SeamJump", tail, ts),
)
cid = cur.lastrowid
for i in range(1, 61):
    if i == 5:
        body = f"first {kw} hit lives here"
    elif i == 35:
        body = f"second {kw} hit midway"
    elif i == 50:
        body = f"see {link}"
    elif i == 60:
        body = tail
    else:
        body = f"filler-{i}"
    cur.execute(
        "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type) "
        "VALUES(?,?,?,0,'received','text')",
        (cid, body, ts + i * 60000),
    )
con.commit()
con.close()
PY
COUNT=$(sql "SELECT COUNT(*) FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');")
[ "$COUNT" = "60" ] && ok "seeded 60 messages with two hits and a link" || bad "expected 60 seeded messages, found $COUNT"

info "1. open the chat and immediately search from inside it"
if ! launch --es open_conversation_address "$NUM"; then bad "could not reopen the chat"; exit 1; fi
sleep 1.2
if view_has "$TAIL"; then ok "chat opened on the newest message"; else bad "chat did not open on the newest message"; exit 1; fi

for i in 1 2 3 4 5 6; do
    if view_has "Set as default SMS app?"; then
        tap_view "Not now" >/dev/null 2>&1 || true
        sleep 0.4
        break
    fi
    sleep 0.3
done

if ! tap_view "More options"; then bad "overflow menu button not found"; exit 1; fi
if ! wait_view "Search"; then bad "Search item not found in the overflow menu"; exit 1; fi
if ! tap_view "Search"; then bad "could not tap Search in the overflow menu"; exit 1; fi
if ! wait_search_screen; then bad "in-chat search overlay did not open"; exit 1; fi
sleep 0.3
apksim input "$INSTANCE" text "$KW" >/dev/null 2>&1
if ! wait_view "$MSG_HIT"; then bad "older hit missing from in-chat search results"; exit 1; fi
ok "in-chat search listed the older hit"

info "2. tap the older hit: stay on it, show the result bar and highlight it"
if ! tap_view "$MSG_HIT"; then bad "could not tap the search result"; exit 1; fi
sleep 1.2
if view_has "Search conversation" || view_has "Search in chat"; then bad "search overlay still open after tapping a result"; else ok "search overlay closed"; fi
if view_has "1/2 results found"; then
    ok "result bar shows 1/2 results found"
else
    bad "result bar did not show 1/2 results found"
fi
if view_has "$MSG_HIT"; then
    ok "chat stayed on the tapped search hit ($(visible_fillers))"
else
    bad "chat snapped away from the tapped search hit (visible fillers: $(visible_fillers))"
fi
if view_text_has_desc "$MSG_HIT" "Search result"; then
    ok "tapped match is highlighted as a search result"
else
    bad "tapped match is not marked as a search result"
fi
if view_has "$TAIL"; then
    bad "newest tail message is visible: the jump was undone back to the bottom"
else
    ok "newest tail message stayed off screen ($(visible_fillers))"
fi
sleep 1.2
if view_has "$MSG_HIT" && ! view_has "$TAIL"; then
    ok "jump and highlight still hold after settling"
else
    bad "jump or highlight did not hold after settling (visible fillers: $(visible_fillers))"
fi

info "3. next/previous move focus, counter and highlight between matches"
NEXT="$(res_string chat_search_next)"
PREV="$(res_string chat_search_previous)"
if tap_view "$NEXT"; then
    sleep 1.5
    if view_has "2/2 results found"; then ok "next moved counter to 2/2 results found"; else bad "next did not move counter to 2/2 results found"; fi
    if view_has "$MSG_HIT2"; then ok "next scrolled to the second match"; else bad "next did not reach the second match ($(visible_fillers))"; fi
    if view_text_has_desc "$MSG_HIT2" "Search result"; then
        ok "second match is highlighted as a search result"
    else
        bad "second match is not marked as a search result"
    fi
    if view_has "$MSG_HIT"; then bad "first match still on screen after moving to the second"; else ok "moved away from the first match"; fi
else
    bad "next-match arrow not found in the result bar"
fi
if tap_view "$PREV"; then
    sleep 1.5
    if view_has "1/2 results found"; then ok "previous moved counter back to 1/2 results found"; else bad "previous did not move counter back to 1/2 results found"; fi
    if view_has "$MSG_HIT"; then ok "previous scrolled back to the first match"; else bad "previous did not reach the first match ($(visible_fillers))"; fi
    if view_text_has_desc "$MSG_HIT" "Search result"; then
        ok "first match is highlighted again"
    else
        bad "first match is not marked again after previous"
    fi
else
    bad "previous-match arrow not found in the result bar"
fi

info "4. link search results use the GM-style link card"
if ! tap_view "More options"; then bad "overflow menu button not found"; exit 1; fi
if ! wait_view "Search"; then bad "Search item not found in the overflow menu"; exit 1; fi
if ! tap_view "Search"; then bad "could not open search again"; exit 1; fi
if ! wait_search_screen; then bad "in-chat search overlay did not reopen"; exit 1; fi
sleep 0.3
apksim input "$INSTANCE" text "KOTAKD" >/dev/null 2>&1
if wait_view "$LINK_URL"; then ok "link card shows the URL title"; else bad "link card URL title missing"; fi
if view_has_exact "$LINK_DOMAIN"; then ok "link card shows the domain on its own line"; else bad "link card domain line missing"; fi

info "5. searching filler shows GM-style results page and jumps into search mode"
apksim ctl "$INSTANCE" quit >/dev/null 2>&1 || true
sleep 0.5
if ! launch --es open_conversation_address "$NUM"; then bad "could not reopen the chat for filler search"; exit 1; fi
sleep 1.2
if ! view_has "$TAIL"; then bad "chat did not reopen on the newest message"; exit 1; fi
for i in 1 2 3 4 5 6; do
    if view_has "Set as default SMS app?"; then
        tap_view "Not now" >/dev/null 2>&1 || true
        sleep 0.4
        break
    fi
    sleep 0.3
done
if ! tap_view "More options"; then bad "overflow menu button not found for filler search"; exit 1; fi
if ! wait_view "Search"; then bad "Search item not found for filler search"; exit 1; fi
if ! tap_view "Search"; then bad "could not open search for filler"; exit 1; fi
if ! wait_search_screen; then bad "search conversation screen did not open"; exit 1; fi
sleep 0.3
apksim input "$INSTANCE" text "filler" >/dev/null 2>&1
if wait_view "filler-1"; then ok "searching filler lists GM-style result cards"; else bad "filler results missing"; fi
if view_has "Starred"; then
    bad "category chips are still shown while searching"
else
    ok "category chips are hidden while searching"
fi
if tap_view "filler-1"; then
    sleep 1.2
    if view_has "1/56 results found"; then ok "tapping filler-1 shows 1/56 results found"; else bad "filler-1 result counter wrong or missing"; fi
    if view_text_has_desc "filler-1" "Search result"; then ok "filler results are highlighted in chat"; else bad "filler result is not highlighted"; fi
else
    bad "could not tap filler-1 result"
fi

echo ""
info "Results: $PASS passed, $FAIL failed"
exit $((FAIL > 0))
