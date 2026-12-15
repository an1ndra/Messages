#!/bin/bash
# Re-runnable check for the issue bot, with no network and no token.
#
# It pulls the "Comment once" step out of .github/workflows/issue-bot.yml, puts
# a fake `gh` on PATH, and asserts the two paths that matter: a fresh issue gets
# one comment, an issue that already carries the marker gets none.
#
#   bash .github/issue-bot/test.sh
set -euo pipefail
cd "$(dirname "$0")/../.."

wf=.github/workflows/issue-bot.yml
reply=.github/issue-bot/reply.md
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# The step body, dedented: everything under `run: |` until the indentation drops.
awk '
  /^      - name: Comment once/ { in_step = 1 }
  in_step && /^        run: \|/ { body = 1; next }
  body && /^        [^ ]/ { exit }
  body { sub(/^          /, ""); print }
' "$wf" > "$tmp/step.sh"

if [ ! -s "$tmp/step.sh" ]; then
  echo "FAIL: could not extract the run block from $wf"
  exit 1
fi
bash -n "$tmp/step.sh" || { echo "FAIL: step is not valid bash"; exit 1; }

mkdir -p "$tmp/bin"
cat > "$tmp/bin/gh" <<'SH'
#!/bin/bash
case "$1 ${2:-}" in
  "api "*)
    echo "${FAKE_HAS_MARKER:-0}"
    exit 0 ;;
  "issue comment")
    : "${FAKE_POSTED:?}"          # the caller sets this to a file to record a post
    echo "$@" > "$FAKE_POSTED"
    exit 0 ;;
  *)
    echo "unexpected gh call: $*" >&2
    exit 1 ;;
esac
SH
chmod +x "$tmp/bin/gh"

run() {
  PATH="$tmp/bin:$PATH" \
  GH_TOKEN=fake REPO=owner/repo ISSUE=42 \
  FAKE_HAS_MARKER="$1" FAKE_POSTED="$tmp/posted" \
  bash "$tmp/step.sh"
}

fail=0
rm -f "$tmp/posted"
if out=$(run 0 2>&1); then
  if grep -q 'issue comment 42' "$tmp/posted" 2>/dev/null &&
     grep -q -- '--body-file .github/issue-bot/reply.md' "$tmp/posted"; then
    echo "PASS: a fresh issue gets one comment from $reply"
  else
    echo "FAIL: no comment posted on a fresh issue"; echo "$out"; fail=1
  fi
else
  echo "FAIL: the step errored on a fresh issue"; echo "$out"; fail=1
fi

rm -f "$tmp/posted"
if out=$(run 1 2>&1); then
  if [ -f "$tmp/posted" ]; then
    echo "FAIL: commented again on an issue that already has the reply"; fail=1
  elif ! grep -q 'already carries the standard reply' <<<"$out"; then
    echo "FAIL: skipped the post but said nothing about why"; echo "$out"; fail=1
  else
    echo "PASS: an issue that already has the reply is left alone"
  fi
else
  echo "FAIL: the step errored when the reply was already there"; echo "$out"; fail=1
fi

if head -1 "$reply" | grep -qx '<!-- issue-bot:v1 -->'; then
  echo "PASS: reply.md starts with the marker the workflow looks for"
else
  echo "FAIL: reply.md does not start with <!-- issue-bot:v1 -->"; fail=1
fi

# Every link into this repo has to name the owner this checkout came from. A
# reworded reply shipped one to github.com/an2ndra, which 404s from every comment
# the bot posts, and nothing caught it. Read from the origin remote, so the check
# needs no network and no hardcoded account name.
remote_owner=$(git config --get remote.origin.url \
  | sed -E 's#.*[:/]([^/]+)/[^/]+(\.git)?$#\1#')
bad_links=""
for owner in $(grep -oE 'github\.com/[A-Za-z0-9_.-]+/Messages' "$reply" \
  | sed 's#github\.com/##;s#/Messages##' | sort -u); do
  [ "$owner" = "$remote_owner" ] || bad_links="$bad_links $owner"
done
if [ -z "$bad_links" ]; then
  echo "PASS: every repo link names this repository's owner ($remote_owner)"
else
  echo "FAIL: reply.md links to a different owner:$bad_links (expected $remote_owner)"
  fail=1
fi

# The reply is the only place the bot points at the documentation. A missing
# link is a silent regression, so assert each one is still a clickable link.
for link in \
  'https://github.com/an1ndra/Messages/wiki/Troubleshooting' \
  'https://github.com/an1ndra/Messages/wiki/Help-Translate' \
  'https://github.com/an1ndra/Messages/wiki'
do
  if grep -qF "]($link)" "$reply"; then
    echo "PASS: reply links to $link"
  else
    echo "FAIL: reply does not link to $link"; fail=1
  fi
done

exit "$fail"
