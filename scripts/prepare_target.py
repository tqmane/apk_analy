#!/usr/bin/env python3
"""Resolve a Play URL/package input into package, canonical URL, title, slug, and listing data."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--target", required=True, help="Google Play URL or package name")
    parser.add_argument("--app-name", default="", help="Optional app directory name override")
    parser.add_argument("--output-json", default="", help="Write resolved metadata JSON here")
    parser.add_argument(
        "--require-listing",
        action="store_true",
        help="Fail if the Play listing cannot be fetched or parsed",
    )
    args = parser.parse_args()

    target = common.parse_target(args.target)
    listing = None
    listing_error = ""
    try:
        listing = common.fetch_listing(target["play_url"])
    except Exception as error:  # noqa: BLE001 - best-effort metadata unless required
        listing_error = str(error)
        if args.require_listing:
            raise

    title = listing.get("title", "") if listing else ""
    slug = common.resolve_slug(title or None, target["package"], args.app_name or None)
    resolved = {
        "target": args.target,
        "package": target["package"],
        "play_url": target["play_url"],
        "title": title or args.app_name or target["package"],
        "slug": slug,
        "listing_version": listing.get("version", "") if listing else "",
        "listing_updated": listing.get("updated", 0) if listing else 0,
        "listing_error": listing_error,
    }

    if args.output_json:
        output = Path(args.output_json)
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(resolved, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    common.write_github_output(
        {
            "package": resolved["package"],
            "play_url": resolved["play_url"],
            "title": resolved["title"],
            "slug": resolved["slug"],
            "listing_version": resolved["listing_version"],
            "listing_updated": resolved["listing_updated"],
            "listing_error": resolved["listing_error"],
        }
    )
    print(json.dumps(resolved, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
