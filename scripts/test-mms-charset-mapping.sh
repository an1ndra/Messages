#!/usr/bin/env bash
# Regression for #722: the WAP charset table must cover every charset the
# MMS store and decoder claim to support, so non-UTF-8 text is not decoded as
# UTF-8 when it is persisted to the provider.
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
info() { printf '\n=== %s ===\n' "$*"; }

LOG="$TMP/mms-charset-mapping-gradle.log"
MMS_RESULTS="$PROJECT_DIR/mms/build/test-results/testDebugUnitTest"
APP_RESULTS="$PROJECT_DIR/app/build/test-results/testDebugUnitTest"
CHARSETS_XML="$MMS_RESULTS/TEST-com.anindra.messages.mms.pdu.CharacterSetsTest.xml"
STORE_XML="$MMS_RESULTS/TEST-com.anindra.messages.mms.store.TelephonyMmsStoreTest.xml"
APP_XML="$APP_RESULTS/TEST-com.anindra.messages.data.MmsSupportTest.xml"

for cand in "$HOME/.local/java/"jdk-21.* "$HOME/tools/jdk21" "$JAVA_HOME"; do
  if [ -x "$cand/bin/java" ]; then export JAVA_HOME="$cand"; break; fi
done

[[ -x "$PROJECT_DIR/gradlew" ]] || { printf 'No gradlew at %s\n' "$PROJECT_DIR"; exit 1; }

rm -f "$CHARSETS_XML" "$STORE_XML" "$APP_XML"

info "Run the charset table, MMS store and decoder tests"
(cd "$PROJECT_DIR" && ./gradlew --continue \
  :mms:testDebugUnitTest \
    --tests 'com.anindra.messages.mms.pdu.CharacterSetsTest' \
    --tests 'com.anindra.messages.mms.store.TelephonyMmsStoreTest.nonUtf8TextIsStoredWithItsDeclaredCharset' \
  :app:testDebugUnitTest \
    --tests 'com.anindra.messages.data.MmsSupportTest.charsetTableAgreesWithDecodeText') >"$LOG" 2>&1
GRADLE_STATUS=$?
if [ "$GRADLE_STATUS" -eq 0 ]; then
  pass "gradle test run succeeded"
else
  fail "gradle test run failed (see $LOG)"
  grep -E 'ComparisonFailure|FAILED|What went wrong|SDK location' "$LOG" | head -20 | sed 's/^/       /'
fi

info "Each changed test reported a pass"
while IFS= read -r line; do
  case "$line" in
    '[PASS] '*) pass "${line#'[PASS] '}" ;;
    '[FAIL] '*) fail "${line#'[FAIL] '}" ;;
  esac
done < <(python3 - "$CHARSETS_XML" "$STORE_XML" "$APP_XML" <<'PY'
import sys, xml.etree.ElementTree as ET

checks = [
    (sys.argv[1], "com.anindra.messages.mms.pdu.CharacterSetsTest", [
        "resolvesTheWapTextCharsets",
        "resolvesTheUnicodeCharsets",
        "unknownCharsetStillFallsBackToUtf8",
    ]),
    (sys.argv[2], "com.anindra.messages.mms.store.TelephonyMmsStoreTest", [
        "nonUtf8TextIsStoredWithItsDeclaredCharset",
    ]),
    (sys.argv[3], "com.anindra.messages.data.MmsSupportTest", [
        "charsetTableAgreesWithDecodeText",
    ]),
]

for path, suite, names in checks:
    try:
        root = ET.parse(path).getroot()
    except Exception as exc:
        for name in names:
            print("[FAIL] %s.%s has no result (%s)" % (suite, name, exc))
        continue
    cases = {c.get("name"): c for c in root.iter("testcase")}
    for name in names:
        case = cases.get(name)
        if case is None:
            print("[FAIL] %s.%s did not run" % (suite, name))
            continue
        failure = case.find("failure")
        error = case.find("error")
        if failure is not None or error is not None:
            detail = (failure if failure is not None else error).get("message", "failed")
            print("[FAIL] %s.%s: %s" % (suite, name, detail))
        else:
            print("[PASS] %s.%s" % (suite, name))
PY
)

printf '\nPASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
