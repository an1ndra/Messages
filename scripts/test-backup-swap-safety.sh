#!/usr/bin/env bash
# Regression for the restore swap race (#780 follow-up):
#   - restoring must wait for an in-flight provider sync and stop new ones;
#   - the old -wal/-shm left by the replaced database are deleted before the
#     new database opens, so Android does not report corruption and wipe it.
source "$(dirname "$0")/env.sh"

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

CLASSES="com.anindra.messages.data.BackupSwapSafetyTest
com.anindra.messages.data.BackupSchemaTest
com.anindra.messages.data.ImportRecoveryTest
com.anindra.messages.BadgeAndBackupWiringTest"
GUARDED="swapWaitsForBackgroundSyncAndBlocksNewOnes
oldWalAndShmAreDeletedBeforeTheNewDatabaseOpens
aNewerBackupIsCheckedBeforeTheDatabaseIsSwapped"
RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
LOG="$TMP/backup-swap-safety-gradle.log"

args=()
while IFS= read -r cls; do
    [ -n "$cls" ] && args+=(--tests "$cls")
done <<<"$CLASSES"

info "Run swap-safety source tests"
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
[ "${TOTAL:-0}" -gt 0 ] && pass "$TOTAL backup/swap tests ran" || fail "no tests ran"
[ "${FAILURES:-0}" = "0" ] && [ "${ERRORS:-0}" = "0" ] && pass "all assertions passed" || fail "failures=${FAILURES:-?} errors=${ERRORS:-?}"
[ -z "$MISSING" ] && pass "all guarded tests reported" || fail "missing: $MISSING"

adb_ root >/dev/null 2>&1 || true
RUN=$(date +%s)
MARK="swap$RUN$$"
NUM="+1555987${RUN: -4}"
DIR="/sdcard/Documents/Messages"
BACKFILE=""

sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sql "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address='$NUM');" >/dev/null 2>&1 || true
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1 || true
    [ -n "$BACKFILE" ] && adb_ shell "run-as '$PKG' sh -c 'rm -f files/$BACKFILE'" >/dev/null 2>&1 || true
    [ -n "$BACKFILE" ] && adb_ shell "rm -f '$DIR/$BACKFILE' /data/local/tmp/$BACKFILE" >/dev/null 2>&1 || true
    adb_ shell "content delete --uri content://sms --where \"address='$NUM'\"" >/dev/null 2>&1 || true
}
trap cleanup EXIT

info "Seed a marker message and export an unencrypted backup"
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
NOW=$(( $(date +%s) * 1000 ))
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,blocked,blocked_at) VALUES('$NUM','$MARK','fixture',$NOW,0,0,0,0);" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM';")
[ -n "$CID" ] || { fail "could not seed marker conversation"; exit $((FAIL > 0)); }
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'$MARK marker',$NOW,0,'received','sms',-1,'$NUM');" >/dev/null
BEFORE=$(sql "SELECT COUNT(*) FROM messages;")
BEFORE_CONV=$(sql "SELECT COUNT(*) FROM conversations;")
pass "seeded marker; database has $BEFORE messages / $BEFORE_CONV conversations"

adb_ shell "rm -f $DIR/messages_backup_*.db" >/dev/null 2>&1 || true
adb_ shell am start -n "$PKG/.MainActivity" --ez backup_export_probe true >/dev/null 2>&1
BACKPATH=""
for _ in $(seq 1 30); do
    sleep 2
    BACKPATH=$(adb_ shell "ls -t $DIR/messages_backup_*.db 2>/dev/null | head -1" | tr -d '\r')
    [ -n "$BACKPATH" ] && break
done
[ -n "$BACKPATH" ] && pass "backup written ($(basename "$BACKPATH"))" || { fail "no backup written"; exit $((FAIL > 0)); }
BACKFILE=$(basename "$BACKPATH")
"$ADB" -s "$ANDROID_SERIAL" exec-out cat "$BACKPATH" > "$TMP/$BACKFILE" 2>/dev/null
[ -s "$TMP/$BACKFILE" ] || { fail "could not pull backup"; exit $((FAIL > 0)); }

info "Restore the backup with probe replace and assert no corruption/loss"
adb_ shell "run-as '$PKG' mkdir -p files" >/dev/null 2>&1 || true
adb_ push "$TMP/$BACKFILE" "/data/local/tmp/$BACKFILE" >/dev/null 2>&1
adb_ shell "run-as '$PKG' sh -c 'cat /data/local/tmp/$BACKFILE > files/$BACKFILE'" >/dev/null 2>&1
adb_ shell am force-stop "$PKG" >/dev/null 2>&1
adb_ logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$PKG/.MainActivity" --es backup_probe "file:///data/data/$PKG/files/$BACKFILE" --es backup_probe_mode replace >/dev/null 2>&1
RESTORED=0
for _ in $(seq 1 60); do
    sleep 2
    CNT=$(sql "SELECT COUNT(*) FROM messages;")
    [ "${CNT:-0}" = "$BEFORE" ] && { RESTORED=1; break; }
done
[ "$RESTORED" = "1" ] && pass "restored all $BEFORE messages intact" || fail "expected $BEFORE, got '${CNT:-?}'"
INTEGRITY=$(sql "PRAGMA integrity_check;")
[ "$INTEGRITY" = "ok" ] && pass "restored database passes integrity_check" || fail "integrity_check: '$INTEGRITY'"
MARKER=$(sql "SELECT COUNT(*) FROM messages WHERE body='$MARK marker';")
[ "$MARKER" = "1" ] && pass "marker message survived restore" || fail "marker missing ($MARKER)"
AFTER_CONV=$(sql "SELECT COUNT(*) FROM conversations;")
[ "$AFTER_CONV" = "$BEFORE_CONV" ] && pass "conversation count preserved ($AFTER_CONV)" || fail "convos $BEFORE_CONV -> ${AFTER_CONV:-?}"

echo ""
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] && echo "=== OK ===" || echo "=== FAILED ==="
exit $((FAIL > 0))
