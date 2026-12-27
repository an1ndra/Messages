import importlib.util
import json
import unittest
from pathlib import Path
from unittest import mock
from urllib.parse import parse_qs, urlparse

_SPEC = importlib.util.spec_from_file_location(
    "update", Path(__file__).with_name("update.py")
)
update = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(update)


class UpdateTest(unittest.TestCase):
    def test_get_json_rejects_non_https_urls(self):
        for url in (
            "file:///etc/passwd",
            "http://example.com/stats.json",
            "ftp://example.com/stats.json",
            "/etc/passwd",
        ):
            with self.subTest(url=url):
                with mock.patch.object(update.urllib.request, "urlopen") as urlopen:
                    with self.assertRaises(ValueError):
                        update._get_json(url)
                urlopen.assert_not_called()

    def test_get_json_accepts_https_urls(self):
        response = mock.MagicMock()
        response.__enter__.return_value = response
        response.read.return_value = b'{"ok": true}'
        with mock.patch.object(update.urllib.request, "urlopen", return_value=response) as urlopen:
            self.assertEqual({"ok": True}, update._get_json("https://example.com/stats.json"))
        request = urlopen.call_args.args[0]
        self.assertEqual("https://example.com/stats.json", request.full_url)
        self.assertEqual(30, urlopen.call_args.kwargs["timeout"])

    def test_sums_only_apk_assets_across_releases(self):
        releases = [
            {
                "assets": [
                    {"name": "Messages-v1.0.38.apk", "download_count": 120},
                    {"name": "mapping.txt", "download_count": 99},
                ]
            },
            {
                "assets": [
                    {"name": "Messages-v1.0.37.APK", "download_count": 30},
                    {"name": "checksum.sha256", "download_count": 7},
                ]
            },
            {"assets": []},
            {
                "draft": True,
                "assets": [{"name": "Messages-next.apk", "download_count": 50}],
            },
        ]
        self.assertEqual(150, update.github_apk_downloads(releases))

    def test_fetches_every_release_page(self):
        pages = [
            [{"assets": [{"name": "a.apk", "download_count": 10}]}],
            [{"assets": [{"name": "b.apk", "download_count": 20}]}],
        ]

        def fake_get(url, token=None, timeout=30):
            self.assertEqual("Bearer test-token", f"Bearer {token}")
            page = int(parse_qs(urlparse(url).query)["page"][0])
            return pages[page - 1] if page <= len(pages) else []

        with mock.patch.object(update, "_get_json", side_effect=fake_get):
            total = update.fetch_github_apk_downloads("owner/repo", "test-token", per_page=1)
        self.assertEqual(30, total)

    def test_fdroid_weekly_counts_are_summed(self):
        weekly = {"2026-09-07": 1310, "2026-09-14": 3053}
        self.assertEqual(4363, update.fdroid_weekly_downloads(weekly))

    def test_fdroid_rejects_empty_or_invalid_counts(self):
        with self.assertRaises(ValueError):
            update.fdroid_weekly_downloads({})
        with self.assertRaises(ValueError):
            update.fdroid_weekly_downloads({"2026-09-07": "many"})
        with self.assertRaises(ValueError):
            update.fdroid_weekly_downloads({"2026-09-07": -1})

    def test_badge_combines_both_sources_and_formats_thousands(self):
        self.assertEqual(
            {
                "schemaVersion": 1,
                "label": "Downloads",
                "message": "24,864",
                "color": "blue",
            },
            update.badge_json(1234, 23630),
        )

    def test_fdroid_version_uses_suggested_version_code(self):
        package_info = {
            "packageName": "com.anindra.messages",
            "suggestedVersionCode": 39,
            "packages": [
                {"versionName": "1.0.36", "versionCode": 39},
                {"versionName": "1.0.34", "versionCode": 37},
            ],
        }
        self.assertEqual("1.0.36", update.fdroid_version_name(package_info))

    def test_fdroid_version_prefers_suggested_version_name(self):
        package_info = {"suggestedVersionName": "1.0.36", "packages": []}
        self.assertEqual("1.0.36", update.fdroid_version_name(package_info))

    def test_fdroid_version_rejects_missing_suggested_package(self):
        with self.assertRaises(ValueError):
            update.fdroid_version_name({"suggestedVersionCode": 99, "packages": []})
        with self.assertRaises(ValueError):
            update.fdroid_version_name(
                {"suggestedVersionCode": 39, "packages": [{"versionCode": 38}]}
            )

    def test_fdroid_badge_formats_version(self):
        self.assertEqual(
            {
                "schemaVersion": 1,
                "label": "F-Droid",
                "message": "v1.0.36",
                "color": "blue",
            },
            update.fdroid_badge_json("1.0.36"),
        )
        self.assertEqual("v1.0.36", update.fdroid_badge_json("v1.0.36")["message"])


if __name__ == "__main__":
    unittest.main()
