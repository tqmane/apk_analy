"""Check registered apps/*/app.json against Google Play and optionally open issues."""

from __future__ import annotations

import argparse
from datetime import datetime
import json
import os
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common

ROOT = Path(__file__).resolve().parents[1]
APPS_DIR = ROOT / "apps"


def load_apps(apps_dir: Path = APPS_DIR) -> list[dict]:
    apps = []
    if not apps_dir.is_dir():
        return apps
    for app_json_path in sorted(apps_dir.glob("*/app.json")):
        try:
            app = json.loads(app_json_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as error:
            raise ValueError(f"Invalid {app_json_path}: {error}") from error
        if not isinstance(app, dict):
            raise ValueError(f"Invalid app metadata: {app_json_path}")
        package = str(app.get("package", "")).strip()
        if not common.PACKAGE_RE.fullmatch(package):
            raise ValueError(f"Invalid package in {app_json_path}: {package!r}")
        baseline = {
            "version": str(app.get("version", "")).strip(),
            "updated": app.get("updated"),
        }
        if not baseline["version"]:
            raise ValueError(f"Missing version in {app_json_path}")
        if type(baseline["updated"]) is not int or baseline["updated"] <= 0:
            raise ValueError(f"Invalid updated timestamp in {app_json_path}")
        app["slug"] = app_json_path.parent.name
        app["package"] = package
        app["play_url"] = app.get("play_url") or common.canonical_play_url(package)
        app["prompt"] = str(app.get("prompt", ""))
        apps.append(app)
    return apps


def ensure_issue(app: dict, current: dict, repository: str, token: str, run_url: str) -> tuple[str, str]:
    marker = f"<!-- apk-analy-google-play:{app['package']}:{current['version']} -->"
    route = f"repos/{repository}/issues"
    page = 1
    while True:
        issues = common.github_api(f"{route}?state=all&per_page=100&page={page}", token)
        if not isinstance(issues, list):
            raise ValueError("GitHub returned an invalid issue list")
        for issue in issues:
            body = issue.get("body") or ""
            if "pull_request" not in issue and marker in body:
                return "Already reported: " + issue["html_url"], str(issue.get("number", ""))
        if len(issues) < 100:
            break
        page += 1
    updated = datetime.fromtimestamp(current["updated"], common.JST).strftime("%Y-%m-%d %H:%M:%S JST")
    name = app.get("name") or app["slug"]
    body = (
        f"{marker}\n\n"
        f"[Google Playの{name}]({app['play_url']})で更新を検知しました。\n\n"
        f"- アプリ: `{name}` (`apps/{app['slug']}`)\n"
        f"- 統合モジュール: `:app` (`dev.tqmane.apkanaly`)\n"
        f"- パッケージ: `{app['package']}`\n"
        f"- バージョン: `{current['version']}`\n"
        f"- ストア更新日時: {updated}\n\n"
        f"このIssueから自動解析・統合LSPosedモジュール更新ワークフローを起動します。\n\n"
        f"[検知したCI実行]({run_url})\n"
    )
    issue = common.github_api(
        route,
        token,
        {
            "title": f"[{name}] Google Play更新 {current['version']} ({updated[:10]})",
            "body": body,
        },
    )
    return "Created: " + issue["html_url"], str(issue.get("number", ""))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--create-issue", action="store_true")
    parser.add_argument("--apps-dir", default=str(APPS_DIR))
    args = parser.parse_args()

    apps = load_apps(Path(args.apps_dir))
    updates = []
    for app in apps:
        baseline = {"version": app["version"], "updated": app["updated"]}
        current = common.fetch_listing(app["play_url"])
        print(f"{app['slug']}: Play={current} baseline={baseline}")
        if common.version_key(current["version"]) <= common.version_key(baseline["version"]):
            print(f"{app['slug']}: no new version since the monitoring baseline")
            continue
        update = {
            "slug": app["slug"],
            "name": app.get("name", app["slug"]),
            "package": app["package"],
            "play_url": app["play_url"],
            "prompt": app["prompt"],
            "version": current["version"],
            "updated": current["updated"],
            "issue_number": "",
        }
        if not args.create_issue:
            print(f"{app['slug']}: update detected (read-only)")
            updates.append(update)
            continue
        repository = os.environ["GITHUB_REPOSITORY"]
        if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
            raise ValueError("Invalid GITHUB_REPOSITORY")
        run_id = os.environ["GITHUB_RUN_ID"]
        if not run_id.isdecimal():
            raise ValueError("Invalid GITHUB_RUN_ID")
        outcome, issue_number = ensure_issue(
            app,
            current,
            repository,
            os.environ["GH_TOKEN"],
            f"https://github.com/{repository}/actions/runs/{run_id}",
        )
        print(f"{app['slug']}: {outcome}")
        if outcome.startswith("Created:"):
            update["issue_number"] = issue_number
            updates.append(update)

    common.write_github_output(
        {
            "has_updates": bool(updates),
            "updates": updates,
        }
    )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, KeyError, IndexError, TypeError, OSError) as error:
        print(f"Update check failed: {error}", file=sys.stderr)
        raise SystemExit(1)
