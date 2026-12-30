#!/usr/bin/env bash
# Regression for #685/#769: the SMS character/segment counter also appears on
# Yemen Mobile (PLMN 42111 in ye), while staying gated to the requested
# provider-and-country pairs on every other SIM.
#
# The JUnit guards cover SmsSegments.countEnabledFor and the composer wiring;
# the runtime check uses the debug fake dual-SIM with its second subscription
# retuned to 42111/ye, types 155 characters and asserts the counter reads
# "5 · 1", then repeats on the US SIM and asserts no counter appears.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.sms.SmsSegmentsTest
com.anindra.messages.data.SimCardsTest"
GUARDED="theCountIsScopedToTheRequestedProviderAndCountry
yemenMobileUsesItsShorterContinuationSegments
yemenMobileShowsTheComposerCountThroughTheSelectedSim
overrideCanRetuneTheSecondSimForProviderChecks"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/yemen-sms-segment-count-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run segment-count and fake-SIM tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL segment-count/SIM tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

if ! adb_ root >/dev/null 2>&1; then
    info "Runtime composer check skipped (adb root unavailable)"
    printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
    exit $((FAIL > 0))
fi

MARK="yemen$(date +%s)$$"
NUM="+15550176900"
sql() { adb_ shell "sqlite3 /data/data/$PKG/databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
pref_set() {
    adb_ shell "run-as $PKG sed -i 's/name=\"sim_subscription_id\" value=\"[^\"]*\"/name=\"sim_subscription_id\" value=\"$1\"/' shared_prefs/messages_settings.xml" >/dev/null 2>&1
}
cleanup() {
    pref_set -1
    sql "DELETE FROM messages WHERE body LIKE '%$MARK%';" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
trap cleanup EXIT

for p in READ_SMS RECEIVE_SMS READ_CONTACTS POST_NOTIFICATIONS; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || true
done

TS=$(date +%s000)
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count) VALUES('$NUM','$MARK','$MARK',$TS,0);" >/dev/null 2>&1
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -n "$CID" ] || { fail "could not seed a conversation"; printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"; exit $((FAIL > 0)); }

counter_text() {
    python3 - "$TMP/ui.decoded.xml" <<'PY'
import re, sys
try:
    s = open(sys.argv[1], encoding="utf-8", errors="replace").read()
except OSError:
    raise SystemExit(0)
m = re.search(r'text="(\d+ · \d+)"', s)
print(m.group(1) if m else "")
PY
}

tap_field() {
    dump_ui >/dev/null 2>&1 || return 1
    local field
    field=$(python3 - "$TMP/ui.xml" <<'PY'
import re, sys
try:
    xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
except OSError:
    raise SystemExit(0)
m = re.search(r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY
)
    [ -n "$field" ] || return 1
    set -- $field
    adb_ shell input tap "$1" "$2" >/dev/null 2>&1; sleep 1
}

type_155() {
    for chunk in 50 50 50 5; do
        adb_ shell input text "$(printf 'a%.0s' $(seq 1 "$chunk"))" >/dev/null 2>&1
        sleep 0.7
    done
}

open_yemen_chat() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 1
    adb_ shell am start -n "$ACT" \
        --ez fake_dual_sim true \
        --es fake_sim_mcc_mnc 42111 \
        --es fake_sim_country_iso ye \
        --es open_conversation_address "$NUM" >/dev/null 2>&1
    sleep 4
}

info "Yemen Mobile (42111/ye) shows the composer count"
pref_set 7
open_yemen_chat
tap_field || { fail "no message field found"; printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"; exit $((FAIL > 0)); }
type_155
GOT=""
for _ in $(seq 1 10); do
    dump_ui >/dev/null 2>&1 || true
    GOT=$(counter_text)
    [ "$GOT" = "5 · 1" ] && break
    sleep 1
done
[ "$GOT" = "5 · 1" ] && pass "the counter reads '5 · 1' on 42111/ye" || fail "expected '5 · 1', saw '${GOT:-nothing}'"
grep -qF 'content-desc="5 characters remaining, 1 messages"' "$TMP/ui.decoded.xml" &&
    pass "the count carries its spoken description" || fail "no spoken description for the count"

info "A Yemen Mobile multipart draft counts 146 per continuation"
# 155 + 10 = 165: first segment 160, then one 146-char continuation, 141 left.
adb_ shell input text "aaaaaaaaaa" >/dev/null 2>&1
GOT=""
for _ in $(seq 1 10); do
    dump_ui >/dev/null 2>&1 || true
    GOT=$(counter_text)
    [ "$GOT" = "141 · 2" ] && break
    sleep 1
done
[ "$GOT" = "141 · 2" ] && pass "the multipart counter reads '141 · 2' on 42111/ye" || fail "expected '141 · 2', saw '${GOT:-nothing}'"

info "A US SIM still has no counter on the same draft"
pref_set 1
open_yemen_chat
tap_field || { fail "no message field found (US SIM)"; printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"; exit $((FAIL > 0)); }
type_155
dump_ui >/dev/null 2>&1 || true
[ -z "$(counter_text)" ] && pass "no segment count on 310260/us" || fail "count shown for the wrong provider/country ('$(counter_text)')"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
