import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

import check_play_updates as check
import play_common as common

BASE = {"version": "3.99.1", "updated": 1793791552}
NEW = {"version": "4.0.0", "updated": 1794396352}


def listing(version="3.99.1", updated=1793791552, title="Example App"):
    details = [None] * 146
    details[0] = [title]
    details[140] = [[[version]]]
    details[145] = [["Nov 4, 2026", [updated, 0]]]
    data = [None, [None, None, details]]
    return "AF_initDataCallback({key: 'ds:5', hash: 'x', data:" + json.dumps(data) + ", sideChannel: {}});"


class PlayParsingTest(unittest.TestCase):
    def test_extracts_version_timestamp_and_title(self):
        parsed = common.parse_listing("<div>9.9.9</div>" + listing(title="My App"))
        self.assertEqual({**BASE, "title": "My App"}, parsed)

    def test_invalid_or_ambiguous_store_data_raises(self):
        for html in (
            "consent page",
            listing() + listing(),
            listing("Varies with device"),
            listing(updated=None),
            listing(updated=True),
            listing(updated=-1),
            "AF_initDataCallback({key: 'ds:5', data:[]});",
        ):
            with self.subTest(html=html[:50]), self.assertRaises((ValueError, TypeError, IndexError)):
                common.parse_listing(html)

    def test_parse_target_accepts_package_url_and_market_url(self):
        self.assertEqual("com.example.app", common.parse_target("com.example.app")["package"])
        url = common.parse_target(
            "https://play.google.com/store/apps/details?id=com.example.app&hl=ja&gl=US"
        )
        self.assertEqual("com.example.app", url["package"])
        self.assertIn("hl=ja", url["play_url"])
        self.assertIn("gl=US", url["play_url"])
        market = common.parse_target("market://details?id=com.example.app")
        self.assertEqual("com.example.app", market["package"])
        with self.assertRaises(ValueError):
            common.parse_target("https://example.com/not-play")

    def test_slug_resolution_and_version_order(self):
        self.assertEqual("bereal", common.resolve_slug("BeReal. Your friends for real.", "com.bereal.ft"))
        self.assertEqual("custom-name", common.resolve_slug("Whatever", "com.example.app", "Custom Name"))
        self.assertEqual("com-example-app", common.resolve_slug("日本語タイトル", "com.example.app"))
        self.assertGreater(common.version_key("4.0.0"), common.version_key("3.100.0"))
        self.assertEqual(common.version_key("1.0.0-beta"), common.version_key("1.0.0-beta"))


class PlayUpdateCheckTest(unittest.TestCase):
    def make_apps_dir(self, version="3.99.1"):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        apps_dir = Path(temp.name) / "apps"
        app_dir = apps_dir / "example"
        app_dir.mkdir(parents=True)
        (app_dir / "app.json").write_text(
            json.dumps(
                {
                    "name": "Example App",
                    "slug": "example",
                    "package": "com.example.app",
                    "play_url": common.canonical_play_url("com.example.app"),
                    "version": version,
                    "updated": BASE["updated"],
                    "prompt": "Do the thing",
                    "status": "complete",
                }
            ),
            encoding="utf-8",
        )
        return apps_dir

    def test_load_apps_validates_metadata(self):
        apps_dir = self.make_apps_dir()
        apps = check.load_apps(apps_dir)
        self.assertEqual(1, len(apps))
        self.assertEqual("example", apps[0]["slug"])
        bad = apps_dir / "bad"
        bad.mkdir()
        (bad / "app.json").write_text(json.dumps({"package": "not a package", "version": "1.0.0", "updated": 1}))
        with self.assertRaises(ValueError):
            check.load_apps(apps_dir)

    def test_same_or_older_version_is_not_an_update(self):
        apps_dir = self.make_apps_dir()
        for current in (
            BASE,
            {**BASE, "updated": NEW["updated"]},
            {"version": "3.99.0", "updated": NEW["updated"]},
        ):
            with self.subTest(current=current), patch.object(common, "fetch_listing", return_value=current), \
                    patch.object(check, "ensure_issue") as ensure, \
                    patch.object(sys, "argv", ["check", "--apps-dir", str(apps_dir)]):
                check.main()
                ensure.assert_not_called()

    def test_new_update_creates_issue_with_marker_and_links(self):
        with patch.object(
            common,
            "github_api",
            side_effect=[[], {"html_url": "https://github.com/example/repo/issues/1", "number": 1}],
        ) as api:
            outcome, number = check.ensure_issue(
                {"slug": "example", "name": "Example App", "package": "com.example.app",
                 "play_url": common.canonical_play_url("com.example.app")},
                NEW,
                "example/repo",
                "synthetic-token",
                "https://github.com/example/repo/actions/runs/1",
            )
        self.assertTrue(outcome.startswith("Created:"))
        self.assertEqual("1", number)
        payload = api.call_args.args[2]
        self.assertIn("4.0.0", payload["title"])
        self.assertIn("apk-analy-google-play:com.example.app:4.0.0", payload["body"])
        self.assertIn("/actions/runs/1", payload["body"])

    def test_issue_deduplication_paginates_and_ignores_prs(self):
        marker = "<!-- apk-analy-google-play:com.example.app:4.0.0 -->"
        first = [{"pull_request": {}, "body": marker}] * 100
        second = [{"state": "closed", "body": marker, "html_url": "https://github.com/example/repo/issues/7", "number": 7}]
        with patch.object(common, "github_api", side_effect=[first, second]) as api:
            outcome, number = check.ensure_issue(
                {"slug": "example", "name": "Example", "package": "com.example.app",
                 "play_url": common.canonical_play_url("com.example.app")},
                NEW,
                "example/repo",
                "token",
                "run",
            )
        self.assertIn("Already reported:", outcome)
        self.assertEqual("7", number)
        self.assertEqual(2, api.call_count)
        self.assertIn("page=2", api.call_args.args[0])

    def test_main_writes_updates_matrix_output(self):
        apps_dir = self.make_apps_dir()
        with tempfile.TemporaryDirectory() as tmp:
            out_file = Path(tmp) / "github_output.txt"
            env = {
                "GITHUB_REPOSITORY": "example/repo",
                "GITHUB_RUN_ID": "123",
                "GH_TOKEN": "synthetic-token",
                "GITHUB_OUTPUT": str(out_file),
            }
            with patch.object(common, "fetch_listing", return_value={**NEW, "title": "Example App"}), \
                    patch.object(check, "ensure_issue", return_value=(
                        "Created: https://github.com/example/repo/issues/45", "45")), \
                    patch.object(sys, "argv", ["check", "--create-issue", "--apps-dir", str(apps_dir)]), \
                    patch.dict(os.environ, env, clear=False):
                check.main()
            text = out_file.read_text(encoding="utf-8")
            self.assertIn("has_updates=true\n", text)
            payload = [line.split("updates=", 1)[1] for line in text.splitlines() if line.startswith("updates=")][0]
            updates = json.loads(payload)
            self.assertEqual("example", updates[0]["slug"])
            self.assertEqual("4.0.0", updates[0]["version"])
            self.assertEqual("45", updates[0]["issue_number"])
            self.assertEqual("Do the thing", updates[0]["prompt"])


if __name__ == "__main__":
    unittest.main()
