#!/usr/bin/env bash
# Keep the German blocked-folder labels aligned with the app's vocabulary.
# Crowdin re-exports the older "Spam und blockiert" wording on every sync, which
# breaks BlockedFolderLabelTest because the folder has no spam classification.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FILE="$ROOT/app/src/main/res/values-de/strings_conversations.xml"
[ -f "$FILE" ] || exit 0
python3 - "$FILE" <<'PY'
import re, sys
path = sys.argv[1]
with open(path, encoding="utf-8") as f:
    s = f.read()
orig = s
s = re.sub(
    r'(<string name="conversations_spam_blocked">)[^<]*(</string>)',
    r'\g<1>Blockiert\g<2>',
    s,
)
s = re.sub(
    r'(<string name="conversations_spam_blocked_empty">)[^<]*(</string>)',
    r'\g<1>Keine blockierten Unterhaltungen\g<2>',
    s,
)
if s != orig:
    with open(path, "w", encoding="utf-8") as f:
        f.write(s)
PY
