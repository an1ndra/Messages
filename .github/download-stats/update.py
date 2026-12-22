#!/usr/bin/env python3
"""Rewrite .github/downloads.json with the combined GitHub + F-Droid downloads."""

from __future__ import annotations

import argparse
import json
import os
import urllib.parse
import urllib.request

PACKAGE = "com.anindra.messages"
FDROID_URL = f"https://grote.gitlab.io/fdroid-metrics-distilled/apps/{PACKAGE}.json"
USER_AGENT = "Messages-download-stats"


def _get_json(url, token=None, timeout=30):
    headers = {"Accept": "application/json", "User-Agent": USER_AGENT}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.load(response)


def github_apk_downloads(releases):
    total = 0
    for release in releases:
        if release.get("draft"):
            continue
        for asset in release.get("assets", []):
            if asset.get("name", "").lower().endswith(".apk"):
                total += int(asset.get("download_count", 0))
    return total


def fetch_github_apk_downloads(repo, token=None, per_page=100):
    total = 0
    page = 1
    while True:
        query = urllib.parse.urlencode({"per_page": per_page, "page": page})
        releases = _get_json(
            f"https://api.github.com/repos/{repo}/releases?{query}", token=token
        )
        if not isinstance(releases, list):
            raise ValueError(f"unexpected GitHub releases response: {releases!r}")
        total += github_apk_downloads(releases)
        if len(releases) < per_page:
            return total
        page += 1


def fdroid_weekly_downloads(weekly):
    if not isinstance(weekly, dict) or not weekly:
        raise ValueError(f"unexpected F-Droid metrics: {weekly!r}")
    total = 0
    for date, count in weekly.items():
        if not isinstance(count, int) or isinstance(count, bool) or count < 0:
            raise ValueError(f"invalid F-Droid count for {date}: {count!r}")
        total += count
    return total


def fetch_fdroid_downloads(url=FDROID_URL):
    return fdroid_weekly_downloads(_get_json(url))


def badge_json(github, fdroid):
    return {
        "schemaVersion": 1,
        "label": "Downloads",
        "message": f"{github + fdroid:,}",
        "color": "blue",
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--repo", default=os.environ.get("GITHUB_REPOSITORY", "an1ndra/Messages")
    )
    parser.add_argument(
        "--token", default=os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    )
    parser.add_argument("--fdroid-url", default=FDROID_URL)
    parser.add_argument("--output", default=".github/downloads.json")
    args = parser.parse_args()

    github = fetch_github_apk_downloads(args.repo, args.token)
    fdroid = fetch_fdroid_downloads(args.fdroid_url)
    with open(args.output, "w", encoding="utf-8") as output:
        json.dump(badge_json(github, fdroid), output, indent=2)
        output.write("\n")
    print(f"GitHub APK downloads: {github:,}")
    print(f"F-Droid downloads: {fdroid:,}")
    print(f"Total: {github + fdroid:,}")


if __name__ == "__main__":
    main()
