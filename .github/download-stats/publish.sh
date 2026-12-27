#!/usr/bin/env bash
# Commits the refreshed badge JSON to the repository default branch.
set -euo pipefail

DEFAULT_BRANCH="${DEFAULT_BRANCH:-Develop}"

cat .github/downloads.json
cat .github/fdroid.json
if git diff --quiet -- .github/downloads.json .github/fdroid.json; then
    echo "Badges unchanged, nothing to commit"
    exit 0
fi
git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
TOTAL=$(python3 -c "import json; print(json.load(open('.github/downloads.json'))['message'])")
VERSION=$(python3 -c "import json; print(json.load(open('.github/fdroid.json'))['message'])")
git add .github/downloads.json .github/fdroid.json
git commit -m "chore: update stats badges ($TOTAL downloads, F-Droid $VERSION)"
git push origin "HEAD:$DEFAULT_BRANCH" \
    || echo "::warning::Could not push badges; README badges will lag"
