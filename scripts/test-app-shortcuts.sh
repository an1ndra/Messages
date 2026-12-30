#!/usr/bin/env bash
# Regression for GM-style app-icon shortcuts:
#   - a static "New conversation" shortcut opens the compose screen;
#   - dynamic shortcuts carry the pinned/recent visible chats with their
#     privacy-safe picture fingerprints, hidden chats never appear;
#   - tapping a conversation shortcut opens that chat in the app.
# Apksim cannot publish launcher shortcuts; runtime assertions require a
# standing AOSP emulator, while the JUnit guards run anywhere.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.sms.AppShortcutsTest
com.anindra.messages.sms.NotificationBubbleTest
com.anindra.messages.sms.NotificationBubbleWiringTest
com.anindra.messages.sms.BubbleContactRefreshTest
com.anindra.messages.widget.WidgetWiringTest"
GUARDED="staticShortcutMatchesTheNewConversationRoute
dynamicShortcutsOpenChatsAndReuseBubbleIdentity
startupAndDataChangesRefreshShortcuts
hiddenConversationsAreExcludedAndCountIsBounded
newConversationLabelIsLocalizedEverywhere"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/app-shortcuts-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run app-shortcut and bubble/widget wiring tests"
rm -rf "$RESULTS"
(cd "$PROJECT_DIR" && ./gradlew :app:testDebugUnitTest --rerun-tasks "${args[@]}") >"$LOG" 2>&1 || true
if [ ! -d "$RESULTS" ]; then
    fail "the tests produced no results (build or compile failed)"
    grep -E '^e: |error:|FAILURE:|FAILED' "$LOG" | head -20 | sed 's/^/       /'
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi

read -r TOTAL FAILURES ERRORS CASES MISSING <<<"$(
  python3 - "$RESULTS" "$(printf '%s\n' "$CLASSES" | tr '\n' ' ')" \
      "$(printf '%s\n' "$GUARDED" | tr '\n' ' ')" <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
results, classes, wanted = sys.argv[1], set(sys.argv[2].split()), sys.argv[3].split()
total = failures = errors = 0
cases = set()
for path in glob.glob(os.path.join(results, 'TEST-*.xml')):
    suite = ET.parse(path).getroot()
    if suite.tag != 'testsuite' or suite.get('name', '') not in classes:
        continue
    total += int(suite.get('tests', 0))
    failures += int(suite.get('failures', 0))
    errors += int(suite.get('errors', 0))
    cases.update(c.get('name') for c in suite.iter('testcase'))
missing = [n for n in wanted if n not in cases]
print(total, failures, errors, len(cases), ' '.join(missing))
PY
)"
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL shortcut/wiring tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

DUMP="$TMP/app-shortcuts-dump.txt"
sql() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
shortcut_dump() { adb_ shell dumpsys shortcut 2>/dev/null | tr -d '\r' > "$DUMP"; }

RUN=$(date +%s)
MARK="sc$RUN$$"
IDS=()
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    if [ "${#IDS[@]}" -gt 0 ]; then
        sql "DELETE FROM messages WHERE conversation_id IN ($(IFS=,; echo "${IDS[*]}")); DELETE FROM conversations WHERE id IN ($(IFS=,; echo "${IDS[*]}"));" >/dev/null 2>&1 || true
    fi
    adb_ shell am start -n "$ACT" >/dev/null 2>&1 || true
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Seed pinned/recent and hidden conversations"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
BASE=$((RUN * 1000))
for i in 1 2 3 4 5 6; do
    ARCHIVED=0; BLOCKED=0; CATEGORY="''"
    [ "$i" = 5 ] && ARCHIVED=1
    [ "$i" = 6 ] && BLOCKED=1
    sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,archived,blocked,pinned,category) VALUES('+1555900${RUN: -3}$i','${MARK} Contact $i','hi',$((BASE + i)),0,$ARCHIVED,$BLOCKED,0,$CATEGORY);" >/dev/null 2>&1
    ID=$(sql "SELECT id FROM conversations WHERE name='${MARK} Contact $i' LIMIT 1;")
    [ -n "$ID" ] && IDS+=("$ID")
done
[ "${#IDS[@]}" = 6 ] && pass "six conversations seeded (four visible, two hidden)" || fail "could not seed conversations"

info "Launcher publishes static and dynamic shortcuts"
adb_ shell am start -n "$ACT" >/dev/null 2>&1
PUBLISHED=0
for _ in $(seq 1 20); do
    shortcut_dump
    if grep -q "id=new_conversation" "$DUMP" &&
       grep -q "id=conversation_${IDS[0]}," "$DUMP"; then PUBLISHED=1; break; fi
    sleep 1
done
[ "$PUBLISHED" = 1 ] && pass "static New conversation and dynamic chat shortcuts published" || fail "shortcuts did not appear in dumpsys shortcut"

info "Only visible recent chats are published, with privacy-safe fingerprints"
grep -q "id=new_conversation" "$DUMP" && pass "static shortcut is registered" || fail "static shortcut missing"
for i in 0 1 2 3; do
    grep -q "id=conversation_${IDS[$i]}," "$DUMP" && pass "shortcut for visible chat $((i + 1)) is present" || fail "shortcut for visible chat $((i + 1)) missing"
done
for i in 4 5; do
    grep -q "id=conversation_${IDS[$i]}," "$DUMP" && fail "hidden chat $((i + 1)) leaked into the launcher" || pass "hidden chat $((i + 1)) is excluded"
done
info "Diagnostics reads the published shortcut icons without leaking names"
adb_ shell am start -n "$ACT" --ez open_settings true >/dev/null 2>&1
sleep 2
scroll_to_layout "Advanced settings" >/dev/null 2>&1 || true
tap_layout "Advanced settings" >/dev/null 2>&1 || true
sleep 1
scroll_to_layout "Diagnostics" >/dev/null 2>&1 || true
tap_layout "Diagnostics" >/dev/null 2>&1 || true
ICONS=""
for _ in $(seq 1 10); do
    layout_json || continue
    ICONS=$(python3 - "$TMP/layout.json" <<'PY'
import json, re, sys
data = open(sys.argv[1]).read()
texts = re.findall(r'"text":"([^"]*)"', data)
for text in texts:
    m = re.search(r'Bubble icons: ([^\n]*)', text.replace('\\n', '\n'))
    if m:
        print(m.group(1))
        break
PY
)
    [ -n "$ICONS" ] && break
    sleep 1
done
[ -n "$ICONS" ] && pass "Diagnostics reports the published shortcut icons" || fail "Diagnostics did not report shortcut icons"
for i in 0 1 2 3; do
    grep -q "conversation_${IDS[$i]} \(AVATAR\|PHOTO\):[0-9a-f]\{16\}" <<<"$ICONS" &&
        pass "visible chat $((i + 1)) has a privacy-safe fingerprint" ||
        fail "visible chat $((i + 1)) has no privacy-safe fingerprint"
done
for i in 4 5; do
    grep -q "conversation_${IDS[$i]}" <<<"$ICONS" && fail "hidden chat $((i + 1)) appears in the shortcut icons" || pass "hidden chat $((i + 1)) has no published icon"
done
grep -q '|' <<<"$ICONS" && fail "a fingerprint still joins its parts with '|'" || pass "fingerprints do not embed the sender's name or number"
grep -q "1555900${RUN: -3}" <<<"$ICONS" && fail "a fingerprint contains the sender's number" || pass "fingerprints do not contain the seeded phone numbers"

info "Static and dynamic shortcut intents open the right screens"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" -a android.intent.action.MAIN --ez open_new_message true >/dev/null 2>&1
sleep 2
layout_json && grep -q "New conversation" "$TMP/layout.json" &&
    pass "New conversation shortcut opens the compose screen" || fail "New conversation shortcut did not open compose"

adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ shell am start -n "$ACT" --el open_conversation_id "${IDS[0]}" >/dev/null 2>&1
sleep 2
layout_json && grep -qF "${MARK} Contact 1" "$TMP/layout.json" &&
    grep -qF "Record voice message" "$TMP/layout.json" &&
    pass "conversation shortcut opens its chat" || fail "conversation shortcut did not open its chat"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
