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
FDROID_API_URL = f"https://f-droid.org/api/v1/packages/{PACKAGE}"
USER_AGENT = "Messages-download-stats"


def _get_json(url, token=None, timeout=30):
    if urllib.parse.urlsplit(url).scheme != "https":
        raise ValueError(f"refusing non-https URL: {url!r}")
    headers = {"Accept": "application/json", "User-Agent": USER_AGENT}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(request, timeout=timeout) as response:  # nosemgrep: python.lang.security.audit.dynamic-urllib-use-detected.dynamic-urllib-use-detected -- https-only enforced above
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


def fdroid_version_name(package_info):
    if not isinstance(package_info, dict):
        raise ValueError(f"unexpected F-Droid package response: {package_info!r}")
    suggested_name = package_info.get("suggestedVersionName")
    if suggested_name:
        return str(suggested_name)
    suggested_code = package_info.get("suggestedVersionCode")
    packages = package_info.get("packages")
    if not isinstance(packages, list) or not packages:
        raise ValueError(f"unexpected F-Droid package response: {package_info!r}")
    for package in packages:
        if (
            isinstance(package, dict)
            and package.get("versionCode") == suggested_code
            and package.get("versionName")
        ):
            return str(package["versionName"])
    raise ValueError(f"no F-Droid package for suggestedVersionCode {suggested_code!r}")


def fetch_fdroid_version(url=FDROID_API_URL):
    return fdroid_version_name(_get_json(url))


def badge_json(github, fdroid):
    return {
        "schemaVersion": 1,
        "label": "Downloads",
        "message": f"{github + fdroid:,}",
        "color": "blue",
    }


def fdroid_badge_json(version):
    message = version if version.startswith("v") else f"v{version}"
    return {
        "schemaVersion": 1,
        "label": "F-Droid",
        "message": message,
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
    parser.add_argument("--fdroid-api-url", default=FDROID_API_URL)
    parser.add_argument("--output", default=".github/downloads.json")
    parser.add_argument("--fdroid-output", default=".github/fdroid.json")
    args = parser.parse_args()

    github = fetch_github_apk_downloads(args.repo, args.token)
    fdroid = fetch_fdroid_downloads(args.fdroid_url)
    version = fetch_fdroid_version(args.fdroid_api_url)
    for path, badge in (
        (args.output, badge_json(github, fdroid)),
        (args.fdroid_output, fdroid_badge_json(version)),
    ):
        with open(path, "w", encoding="utf-8") as output:
            json.dump(badge, output, indent=2)
            output.write("\n")
    print(f"GitHub APK downloads: {github:,}")
    print(f"F-Droid downloads: {fdroid:,}")
    print(f"Total: {github + fdroid:,}")
    print(f"F-Droid version: {version}")


if __name__ == "__main__":
    main()
