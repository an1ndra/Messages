#!/usr/bin/env bash
# Regression: clean cp1252 text whose bytes happen to form valid UTF-8 must
# survive provider mojibake repair unchanged. `café…”` is 63 61 66 E9 85 94:
# strict UTF-8 reads the tail as U+9154 (`酔`), so the repair must not write
# `caf酔` into content://sms or into the app database.
#
# Fails on the pre-fix build: the clean provider row is rewritten to `caf酔`
# and the mangled-script row below still proves genuine repair still works.
source "$(dirname "$0")/env.sh"
set -euo pipefail

PASS=0
FAIL=0
pass() { printf '[PASS] %s\n' "$1"; PASS=$((PASS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; FAIL=$((FAIL + 1)); }
[[ "$ANDROID_SERIAL" == emulator-* ]] || { printf 'Requires a disposable emulator.\n'; exit 1; }
[[ "$(adb_ shell id -u | tr -d '\r')" == 0 ]] || { printf 'Run adb root on the test emulator first.\n'; exit 1; }
PROVDB="${PROVDB:-/data/data/com.android.providers.telephony/databases/mmssms.db}"
STAMP=$(date +%s)
BASE="+1555$(date +%s | tail -c 7)"
CLEAN_ADDR="${BASE}31"
MANGLED_ADDR="${BASE}32"
CLEAN="café…”"
TRUE_CLEAN="Déjà vu ça 😀"
MANGLED=$(python3 -c "import sys; sys.stdout.write(sys.argv[1].encode('utf-8').decode('iso-8859-1'))" "$TRUE_CLEAN")
for value in "$CLEAN" "$MANGLED"; do
    case "$value" in *"'"*|*'"'*|*'$'*|*'\'*|*'`'*) fail 'fixture is shell-safe'; exit 1;; esac
done
[[ "$MANGLED" == *"Ã§"* ]] || { fail 'mangled SMS fixture carries mojibake'; exit 1; }
provider() { adb_ shell "sqlite3 '$PROVDB' \"$1\"" | tr -d '\r'; }
local_query() { adb_ shell "run-as '$PKG' sqlite3 databases/messages.db \"$1\"" | tr -d '\r'; }
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    provider "DELETE FROM sms WHERE address IN ('$CLEAN_ADDR','$MANGLED_ADDR');" >/dev/null || true
    local_query "DELETE FROM message_provider_ids WHERE message_id IN (SELECT id FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$CLEAN_ADDR','$MANGLED_ADDR'))); DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE address IN ('$CLEAN_ADDR','$MANGLED_ADDR')); DELETE FROM conversations WHERE address IN ('$CLEAN_ADDR','$MANGLED_ADDR'); DELETE FROM participants WHERE normalized_destination IN ('$CLEAN_ADDR','$MANGLED_ADDR'); DELETE FROM message_provider_ids WHERE message_id NOT IN (SELECT id FROM messages);" >/dev/null || true
}
trap cleanup EXIT
# Drop orphan provider-id mappings from earlier scratch runs so a reused
# provider _id cannot make sync treat the new fixture as already imported.
local_query "DELETE FROM message_provider_ids WHERE message_id NOT IN (SELECT id FROM messages);" >/dev/null || true
provider "BEGIN; INSERT INTO sms(address,body,date,type,read) VALUES('$CLEAN_ADDR','$CLEAN',${STAMP}007,1,1); INSERT INTO sms(address,body,date,type,read) VALUES('$MANGLED_ADDR','$MANGLED',${STAMP}008,1,1); COMMIT;" >/dev/null
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$CLEAN_ADDR' AND body='$CLEAN';")" == 1 ]] && pass 'clean cp1252 fixture exists in provider' || fail 'clean cp1252 fixture exists in provider'
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$MANGLED_ADDR' AND body='$MANGLED';")" == 1 ]] && pass 'mangled fixture exists in provider' || fail 'mangled fixture exists in provider'
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
adb_ shell am force-stop "$PKG" >/dev/null
adb_ shell am start -n "$ACT" >/dev/null
for _ in $(seq 1 10); do
    clean_now=$(provider "SELECT body FROM sms WHERE address='$CLEAN_ADDR';")
    mangled_now=$(provider "SELECT body FROM sms WHERE address='$MANGLED_ADDR';")
    [[ "$clean_now" == "$CLEAN" && "$mangled_now" == "$TRUE_CLEAN" ]] && break
    sleep 2
done
sleep 2
printf 'provider clean body: [%s]\n' "$(provider "SELECT body FROM sms WHERE address='$CLEAN_ADDR';")"
printf 'provider mangled body after repair: [%s]\n' "$(provider "SELECT body FROM sms WHERE address='$MANGLED_ADDR';")"
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$CLEAN_ADDR' AND body='$CLEAN';")" == 1 ]] && pass 'clean provider SMS body left alone' || fail 'clean provider SMS body left alone'
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$CLEAN_ADDR' AND body<>'$CLEAN';")" == 0 ]] && pass 'clean provider SMS body not rewritten' || fail 'clean provider SMS body not rewritten'
[[ "$(provider "SELECT COUNT(*) FROM sms WHERE address='$MANGLED_ADDR' AND body='$TRUE_CLEAN';")" == 1 ]] && pass 'mangled provider SMS body still repaired' || fail 'mangled provider SMS body still repaired'
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$CLEAN' AND conversation_id IN (SELECT id FROM conversations WHERE address='$CLEAN_ADDR');")" == 1 ]] && pass 'clean local SMS body left alone' || fail 'clean local SMS body left alone'
[[ "$(local_query "SELECT COUNT(*) FROM messages WHERE body='$TRUE_CLEAN' AND conversation_id IN (SELECT id FROM conversations WHERE address='$MANGLED_ADDR');")" == 1 ]] && pass 'mangled local SMS body repaired' || fail 'mangled local SMS body repaired'
printf 'PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
exit $((FAIL > 0))
