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


if __name__ == "__main__":
    unittest.main()
