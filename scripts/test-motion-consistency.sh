#!/usr/bin/env bash
# Regression: motion stays consistent across every screen.
#
# 1. Static: lists animate through the shared Reduce-motion-aware helper, no
#    bare `.animateItem()`, no raw tween/spring outside Motion.kt, and no
#    default AnimatedVisibility enter/exit specs.
# 2. Device: with Reduce motion enabled the app still opens the inbox and a
#    chat without stale or missing content, and without crashing.
#
# On the pre-fix tree the static half fails (seven screens used bare
# `.animateItem()` and CalendarMonthPicker/LegacySettings used raw tween).
source "$(dirname "$0")/env.sh"
set -uo pipefail

PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

SRC="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/java/com/anindra/messages"

info "Every list uses the shared motion-aware helper"
BARE=$(grep -rnF '.animateItem()' "$SRC" --include='*.kt' | grep -v '/theme/Motion.kt' || true)
if [ -n "$BARE" ]; then
    bad "bare .animateItem() still present: $(printf '%s' "$BARE" | head -3)"
else
    ok "no bare .animateItem() calls"
fi
for rel in \
    ui/ConversationsScreen.kt ui/TrashScreen.kt ui/SpamBlockedScreen.kt \
    ui/ScheduledMessagesScreen.kt ui/AddPeopleScreen.kt ui/NewChatScreen.kt \
    ui/NewGroupScreen.kt ui/TransferLogScreen.kt \
    ui/legacy/LegacyConversationsScreen.kt; do
    if grep -q 'animateListItem(' "$SRC/$rel" && grep -q 'LocalReduceMotion.current' "$SRC/$rel"; then
        ok "$rel uses animateListItem with reduce motion"
    else
        bad "$rel is missing the shared motion-aware item animation"
    fi
done

info "No raw tween/spring or default transitions outside Motion.kt"
RAW=$(grep -rnE '\b(tween|spring)\(' "$SRC" --include='*.kt' | grep -v '/theme/Motion.kt' || true)
if [ -n "$RAW" ]; then
    bad "raw tween/spring found: $(printf '%s' "$RAW" | head -3)"
else
    ok "all tweens/springs go through Motion helpers"
fi
DEFAULTS=$(grep -rnE '(fadeIn|fadeOut|scaleIn|scaleOut)\([[:space:]]*\)' "$SRC" --include='*.kt' || true)
if [ -n "$DEFAULTS" ]; then
    bad "default transition spec found: $(printf '%s' "$DEFAULTS" | head -3)"
else
    ok "AnimatedVisibility transitions specify motion tokens"
fi

MARK="mc$(date +%s)$$"
NUM="+1555780${MARK: -3}"
NAME="Motion $MARK"
TS=$(date +%s000)
sql() { adb_ shell "run-as $PKG sqlite3 databases/messages.db \"$1\"" 2>/dev/null | tr -d '\r'; }
PREF_FILE="$TMP/prefs.xml"
set_pref() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1; sleep 0.6
    adb_ shell "run-as $PKG cat shared_prefs/messages_settings.xml" 2>/dev/null > "$PREF_FILE"
    python3 - "$PREF_FILE" "$1" "$2" <<'PY'
import re, sys
path, key, value = sys.argv[1:4]
try:
    data = open(path, encoding="utf-8").read()
except OSError:
    data = ""
if not data.strip():
    data = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
entry = f'    <boolean name="{key}" value="{value}" />'
data, hits = re.subn(rf'<boolean name="{re.escape(key)}" value="[^"]*"', entry.strip(), data)
if hits == 0:
    data = data.replace("</map>", entry + "\n</map>")
open(path, "w", encoding="utf-8").write(data)
PY
    adb_ shell "run-as $PKG sh -c 'cat > shared_prefs/messages_settings.xml'" < "$PREF_FILE" 2>/dev/null || true
}
purge() {
    sql "DELETE FROM messages WHERE body LIKE '%$MARK%';" >/dev/null 2>&1
    sql "DELETE FROM conversations WHERE address='$NUM';" >/dev/null 2>&1
}
cleanup() {
    adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
    purge
    set_pref a11y_reduce_motion false
}
trap cleanup EXIT

adb_ shell am force-stop "$PKG" >/dev/null 2>&1 || true
purge
sql "INSERT INTO conversations(address,name,snippet,timestamp,unread_count,last_is_me,group_title) VALUES('$NUM','$NAME','motion body $MARK',$TS,0,0,'');" >/dev/null
CID=$(sql "SELECT id FROM conversations WHERE address='$NUM' ORDER BY id DESC LIMIT 1;")
sql "INSERT INTO messages(conversation_id,body,timestamp,is_me,status,transport,sub_id,address) VALUES($CID,'motion body $MARK',$TS,0,'received','sms',-1,'$NUM');" >/dev/null

info "Reduce motion keeps the inbox and chat usable"
set_pref a11y_enabled true
set_pref a11y_reduce_motion true
adb_ shell logcat -c >/dev/null 2>&1 || true
adb_ shell am start -n "$ACT" >/dev/null 2>&1
if wait_for_text "$NAME" 15; then
    ok "inbox shows the seeded conversation with Reduce motion on"
else
    bad "inbox did not show the seeded conversation"
fi
if tap_contains "$NAME" >/dev/null 2>&1; then
    sleep 2
    if dump_ui && grep -qF "motion body $MARK" "$TMP/ui.xml"; then
        ok "chat opens with the seeded message"
    else
        bad "chat did not show the seeded message"
    fi
    adb_ shell input keyevent 4 >/dev/null 2>&1
    sleep 1
else
    bad "could not open the seeded conversation"
fi
if adb_ shell logcat -d -b crash 2>/dev/null | grep -q "$PKG"; then
    bad "app crashed during motion consistency check"
else
    ok "no crashes"
fi

echo
echo "PASS=$PASS FAIL=$FAIL"
exit $((FAIL > 0))
