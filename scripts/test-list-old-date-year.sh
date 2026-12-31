#!/usr/bin/env bash
# Old conversations in the inbox must show their year (e.g. Dec 28, 2025),
# while this year's conversations keep the short day+month label.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

NUM_A="+15557382025"
NUM_B="+15557382023"
NAME_A="Old Year Alpha"
NAME_B="Old Year Beta"
TS_A=$(python3 -c "import datetime, calendar; print(calendar.timegm(datetime.datetime(2025,12,28,10,0,0).timetuple())*1000)")
TS_B=$(python3 -c "import datetime, calendar; print(calendar.timegm(datetime.datetime(2023,1,23,10,0,0).timetuple())*1000)")

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$NUM_A','$NUM_B'));" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$NUM_A','$NUM_B'));" >/dev/null
    sql "DELETE FROM conversations WHERE address IN ('$NUM_A','$NUM_B');" >/dev/null
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    purge
}
trap cleanup EXIT

adb_ shell am force-stop "$PKG" >/dev/null 2>&1
purge

info "Seed conversations from 2025 and 2023"
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM_A','$NAME_A','old alpha message',$TS_A,0,0,'');" >/dev/null
CID_A=$(sql "SELECT id FROM conversations WHERE address='$NUM_A' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_A,'old alpha message',$TS_A,0,'received','sms',-1,'$NUM_A');" >/dev/null
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM_B','$NAME_B','old beta message',$TS_B,0,0,'');" >/dev/null
CID_B=$(sql "SELECT id FROM conversations WHERE address='$NUM_B' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID_B,'old beta message',$TS_B,0,'received','sms',-1,'$NUM_B');" >/dev/null
if [ -n "$CID_A" ] && [ -n "$CID_B" ]; then
    ok "seeded old-year conversations"
else
    bad "seed failed"
    exit 1
fi

info "Open inbox and read the row labels"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
if wait_for_text "$NAME_A" 15; then
    ok "inbox shows the seeded rows"
else
    bad "inbox did not show the seeded rows"
fi
ROW_A=$(grep -o 'content-desc="[^"]*"' "$TMP/ui.xml" | grep -F "$NAME_A" | head -1 || true)
ROW_B=$(grep -o 'content-desc="[^"]*"' "$TMP/ui.xml" | grep -F "$NAME_B" | head -1 || true)
if printf '%s' "$ROW_A" | grep -q '2025'; then
    ok "2025 conversation includes the year (${ROW_A})"
else
    bad "2025 conversation is missing its year (${ROW_A:-missing})"
fi
if printf '%s' "$ROW_B" | grep -q '2023'; then
    ok "2023 conversation includes the year (${ROW_B})"
else
    bad "2023 conversation is missing its year (${ROW_B:-missing})"
fi

if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad "app crashed on inbox"
else
    ok "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
