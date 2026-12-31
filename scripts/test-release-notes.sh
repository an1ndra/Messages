#!/usr/bin/env bash
# Regression for the two release note files and the GitHub release body:
#  - F-Droid/Play store changelog: <=500 chars, `fastlane/.../changelogs/<code>.txt`
#  - GitHub detailed notes: docs/releases/<tag>.md, grouped sections with issue/PR links
# GitHub's own "What's Changed" PR list stays disabled; the release body carries
# markers so edits to the detailed .md auto-sync to the published release.
#
# Static: it reads the workflow and the changelog, so it runs on any machine
# with the repo checked out — no emulator, no device.
#
# Fails on the pre-fix tree: the workflow writes only the toolchain block and
# sets generate_release_notes: true.
#
# Run: scripts/test-release-notes.sh
set -uo pipefail
cd "$(dirname "$0")/.."

PASS=0; FAIL=0
ok()  { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad() { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }
info() { echo -e "\n=== $* ==="; }

WF=.github/workflows/release.yml
GRADLE=app/build.gradle.kts

[ -f "$WF" ] || { bad "no $WF"; echo "PASS=0 FAIL=1"; exit 1; }

CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$GRADLE" | head -1)
NAME=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' "$GRADLE" | head -1)
NOTE="fastlane/metadata/android/en-US/changelogs/${CODE}.txt"
info "Releasing $NAME ($CODE)"

info "The changelog exists and fits the store limit"
if [ -s "$NOTE" ]; then
    ok "$NOTE exists"
else
    bad "$NOTE is missing; F-Droid would have no note for $CODE"
    echo "PASS=$PASS FAIL=$FAIL"
    exit 1
fi
CHARS=$(wc -m < "$NOTE" | tr -d ' ')
if [ "$CHARS" -le 500 ]; then
    ok "the note is $CHARS characters (limit 500)"
else
    bad "the note is $CHARS characters, over the 500 limit"
fi
HEAD=$(head -1 "$NOTE")
case "$HEAD" in
    "New in $NAME:"|"Fixes since "*":") ok "the note opens with '$HEAD'" ;;
    *) bad "the first line '$HEAD' does not name $NAME" ;;
esac
if grep -q '^• ' "$NOTE"; then
    ok "bullets use the • marker"
else
    bad "no • bullets found"
fi

info "The detailed GitHub release notes file exists"
GH_NOTE="docs/releases/v${NAME}.md"
if [ -s "$GH_NOTE" ]; then
    ok "$GH_NOTE exists"
else
    bad "$GH_NOTE is missing; GitHub release would have no detailed notes"
fi
if head -1 "$GH_NOTE" | grep -qE "^(### New in |### Fixes since )"; then
    ok "the detailed notes open with a themed heading"
else
    bad "the detailed notes do not start with '### New in' or '### Fixes since'"
fi
if grep -qE '\[#([0-9]+)\]\(https://github.com/.*/issues/|\[PR #[0-9]+\]\(https://github.com/.*/pull/' "$GH_NOTE"; then
    ok "the detailed notes include issue/PR links"
else
    bad "the detailed notes have no issue/PR links"
fi

info "The workflow seeds the GitHub body from the detailed notes file"
if grep -q 'fastlane/metadata/android/en-US/changelogs/' "$WF"; then
    ok "release.yml validates the fastlane changelog"
else
    bad "release.yml does not reference the fastlane changelog"
fi
if grep -q 'changelogs/${CODE}.txt' "$WF"; then
    ok "the store changelog is selected by versionCode"
else
    bad "the store changelog is not selected by versionCode"
fi
if grep -q 'docs/releases/${GITHUB_REF_NAME}.md' "$WF"; then
    ok "release.yml reads the detailed GitHub notes by tag"
else
    bad "release.yml does not read docs/releases/<tag>.md"
fi
if grep -q '<!-- release-notes:start -->' "$WF" && grep -q '<!-- release-notes:end -->' "$WF"; then
    ok "the GitHub body carries release-notes markers for syncing"
else
    bad "the GitHub body markers are missing"
fi
if grep -qE 'generate_release_notes:\s*false' "$WF"; then
    ok "GitHub's own PR list is not appended"
else
    bad "generate_release_notes is not false; the PR list would follow the note"
fi
if grep -q 'Toolchain used for this build' "$WF" && grep -q 'APK SHA-256' "$WF"; then
    ok "the toolchain block and APK digest are kept"
else
    bad "the toolchain block or APK digest is missing"
fi

P1=$(grep -n 'Compose GitHub release notes' "$WF" | cut -d: -f1 | head -1)
P2=$(grep -n 'Publish GitHub Release' "$WF" | cut -d: -f1 | head -1)
if [ -n "$P1" ] && [ -n "$P2" ] && [ "$P1" -lt "$P2" ]; then
    ok "the note is composed before the release is published"
else
    bad "the notes step is missing or runs after publish ($P1/$P2)"
fi
if grep -q '"Compose GitHub release notes"' app/src/test/java/com/anindra/messages/ci/ReleaseNotesTest.kt; then
    ok "the JUnit guard pins the same notes step as the workflow"
else
    bad "the JUnit guard still anchors on a stale notes step"
fi

info "Published release notes can auto-sync from the .md file"
SYNC=.github/workflows/release-notes-sync.yml
if [ -f "$SYNC" ]; then
    ok "$SYNC exists"
else
    bad "$SYNC is missing"
fi
if grep -q 'docs/releases/v\*.md' "$SYNC" && grep -q 'scripts/update-release-notes.py' "$SYNC"; then
    ok "the sync workflow watches docs/releases and uses the updater"
else
    bad "the sync workflow trigger or updater is missing"
fi
if grep -q 'gh release edit' "$SYNC"; then
    ok "the sync workflow edits the published release"
else
    bad "the sync workflow never updates the release"
fi
python3 - <<'PY2'
import subprocess, tempfile, pathlib
body = """<!-- release-toolchain:start -->
### Toolchain used for this build
- APK SHA-256: `abc`
<!-- release-toolchain:end -->

<!-- release-notes:start -->
old notes
<!-- release-notes:end -->

**Full Changelog**: https://example.test/compare

## VirusTotal Scan Report
ok
"""
notes = "### New in 9.9.9\n\n- New thing ([#1](https://github.com/an1ndra/Messages/issues/1), [PR #2](https://github.com/an1ndra/Messages/pull/2))."
with tempfile.TemporaryDirectory() as d:
    d = pathlib.Path(d)
    (d/"body.md").write_text(body)
    (d/"notes.md").write_text(notes)
    r = subprocess.run(["python3", "scripts/update-release-notes.py", "--body", str(d/"body.md"), "--notes", str(d/"notes.md"), "--out", str(d/"out.md")])
    out = (d/"out.md").read_text() if (d/"out.md").exists() else ""
    ok = r.returncode == 0 and "New thing" in out and "old notes" not in out and "APK SHA-256" in out and "VirusTotal Scan Report" in out and "**Full Changelog**" in out
    print("  [PASS] updater replaces only the marked notes block" if ok else "  [FAIL] updater did not preserve surrounding sections")
    raise SystemExit(0 if ok else 1)
PY2
SYNC_OK=$?
if [ "$SYNC_OK" -eq 0 ]; then PASS=$((PASS + 1)); else FAIL=$((FAIL + 1)); fi

echo
echo "PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
