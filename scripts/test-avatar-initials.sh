#!/usr/bin/env bash
# An avatar's initial has to sit in the middle of its circle.
#
# Reported: on a two-member group's avatar the "A" and "P" sat on the bottom
# edge of their dots, not in the centre. The initial was styled as
# `titleLarge.copy(fontSize = …)`, which kept the style's 28sp line height; the
# Box centred that line box, so the ~10sp glyph ended up at its bottom.
#
# The avatar cannot be read from a UI dump, so PersonAvatar logs what it
# measured (`AvatarGlyph key=… circle=… box=… cap=…`, all dp). This script seeds
# a two-member group, opens its chat, and asserts from those lines that the text
# box fits the dot and the letter's ink is centred.
#
# Fails on the old build: box exceeds the dot and cap sits near its bottom.
#
# Run: scripts/test-avatar-initials.sh
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$1"; }

MARK="avatar$(date +%s)$$"
T1="Avamark${MARK: -3}"
T2="Beamark${MARK: -3}"
TITLE="$T1, $T2"
ADDR="+1555996${MARK: -3}"
R1="+1555997${MARK: -3}"
R2="+1555998${MARK: -3}"

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }

purge() {
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR');" >/dev/null
    sql "DELETE FROM conversation_recipients WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$ADDR');" >/dev/null
    sql "DELETE FROM conversations WHERE address='$ADDR';" >/dev/null
    adb_ shell content delete --uri content://sms --where "address='$ADDR'" >/dev/null 2>&1 || true
}

cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1
    purge
}
trap cleanup EXIT

for p in READ_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell svc power stayon true >/dev/null 2>&1 || true
adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_ shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG"; sleep 1
purge

info "Seed a two-member group (its avatar is two initials)"
NOW=$(( $(date +%s) * 1000 ))
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title)
     VALUES('$ADDR','$TITLE','fixture',$NOW,0,0,'$TITLE');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$ADDR' ORDER BY id DESC LIMIT 1;")
[ -n "$CID" ] || { fail "could not seed the group"; exit 1; }
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address)
     VALUES($CID,'fixture',$NOW,0,'received','sms',-1,'$ADDR');" >/dev/null
sql "INSERT OR IGNORE INTO conversation_recipients(conversation_id,address)
     VALUES($CID,'$R1'),($CID,'$R2');" >/dev/null
pass "seeded group '$TITLE' (id $CID)"

info "Open the chat and read the avatar probe"
adb_ shell logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" --es open_conversation_address "$ADDR" >/dev/null 2>&1
sleep 8
LINES=$(adb_ shell "logcat -d -s AvatarGlyph" 2>/dev/null | tr -d '\r' | grep -F "$T1")
[ -n "$LINES" ] || { fail "no AvatarGlyph probe for the group (is the app installed?)"; exit 1; }

python3 - "$LINES" <<'PY' > /tmp/opencode/avatar-probes.txt
import re, sys
lines = [l for l in sys.argv[1].splitlines() if 'AvatarGlyph' in l]
probes = []
for l in lines:
    m = re.search(r'circle=([0-9.]+) box=([0-9.]+) cap=([0-9.]+)', l)
    if m:
        probes.append(tuple(float(v) for v in m.groups()))
print(('OK' if len(probes) >= 2 else 'BAD') + f'|both initials reported ({len(probes)} probes)')
for circle, box, cap in probes:
    print(('OK' if box <= circle + 0.5 else 'BAD') +
          f'|text box {box:.2f}dp fits the {circle:.2f}dp dot')
    print(('OK' if abs(cap - circle / 2) <= circle * 0.12 else 'BAD') +
          f'|letter ink at {cap:.2f}dp, dot centre {circle/2:.2f}dp')
PY
while IFS='|' read -r verdict message; do
    [ "$verdict" = "OK" ] && pass "$message" || fail "$message"
done < /tmp/opencode/avatar-probes.txt
echo "  probes:"
printf '%s\n' "$LINES" | sed 's/^/    /'

if adb_ shell "logcat -d -b crash" 2>/dev/null | grep -q "$PKG"; then
    fail "app crashed while opening the group"
else
    pass "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
