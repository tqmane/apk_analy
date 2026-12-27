"""Shared Google Play parsing, target normalization, and GitHub API helpers."""

from __future__ import annotations

import json
import os
import re
from datetime import datetime, timedelta, timezone
from urllib.parse import parse_qs, urlparse
from urllib.request import Request, urlopen

PLAY_BASE = "https://play.google.com/store/apps/details"
PACKAGE_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+$")
VERSION_RE = re.compile(r"^[0-9]+(?:\.[0-9]+)+(?:[-+][0-9A-Za-z.-]+)?$")
JST = timezone(timedelta(hours=9), "JST")


def canonical_play_url(package: str, hl: str = "en", gl: str = "JP") -> str:
    return f"{PLAY_BASE}?id={package}&hl={hl}&gl={gl}"


def parse_target(target: str) -> dict:
    """Accept a Google Play URL (or market URL) or a bare package name."""
    value = target.strip()
    if PACKAGE_RE.fullmatch(value):
        package = value
        hl, gl = "en", "JP"
    else:
        parsed = urlparse(value)
        if parsed.scheme == "market" and parsed.netloc == "details":
            query = parse_qs(parsed.query)
        elif parsed.scheme in {"http", "https"} and parsed.netloc in {
            "play.google.com",
            "www.play.google.com",
        }:
            query = parse_qs(parsed.query)
        else:
            raise ValueError(f"Unsupported Google Play URL or package name: {target}")
        package = (query.get("id") or [""])[0]
        if not PACKAGE_RE.fullmatch(package):
            raise ValueError(f"Google Play URL is missing a valid package id: {target}")
        hl = (query.get("hl") or ["en"])[0] or "en"
        gl = (query.get("gl") or ["JP"])[0] or "JP"
        if not re.fullmatch(r"[A-Za-z]{2,3}(?:-[A-Za-z0-9]+)?", hl):
            hl = "en"
        if not re.fullmatch(r"[A-Za-z]{2}", gl):
            gl = "JP"
    return {
        "package": package,
        "play_url": canonical_play_url(package, hl, gl),
        "hl": hl,
        "gl": gl,
    }


def validate_snapshot(snapshot: dict) -> dict:
    version, updated = snapshot["version"], snapshot["updated"]
    if not isinstance(version, str) or not VERSION_RE.fullmatch(version):
        raise ValueError("Google Play did not expose a valid app version")
    if type(updated) is not int or updated <= 0:
        raise ValueError("Google Play did not expose a valid update timestamp")
    datetime.fromtimestamp(updated, JST)
    title = snapshot.get("title")
    if title is not None and (not isinstance(title, str) or not title.strip()):
        raise ValueError("Google Play did not expose a valid app title")
    result = {"version": version, "updated": updated}
    if title:
        result["title"] = title.strip()
    return result


def parse_listing(html: str) -> dict:
    # Play's embedded ds:5 metadata, also used by google-play-scraper's Detail spec.
    matches = list(
        re.finditer(
            r"AF_initDataCallback\(\{\s*key:\s*['\"]ds:5['\"],.*?\bdata\s*:",
            html,
            re.S,
        )
    )
    if len(matches) != 1:
        raise ValueError("Google Play app metadata is missing or ambiguous")
    data, _ = json.JSONDecoder().raw_decode(html[matches[0].end() :].lstrip())
    details = data[1][2]
    title = None
    try:
        candidate = details[0][0]
        if isinstance(candidate, str):
            title = candidate
    except (IndexError, TypeError):
        title = None
    return validate_snapshot(
        {"version": details[140][0][0][0], "updated": details[145][0][1][0], "title": title}
    )


def fetch_listing(play_url: str) -> dict:
    request = Request(play_url, headers={"User-Agent": "Mozilla/5.0"})
    with urlopen(request, timeout=30) as response:
        return parse_listing(response.read().decode("utf-8"))


def version_key(version: str):
    core, _, suffix = version.partition("-")
    core = core.partition("+")[0]
    numbers = tuple(int(part) for part in re.findall(r"\d+", core)) or (0,)
    return numbers, (0, suffix) if suffix else (1, "")


def slugify(value: str, fallback: str = "") -> str:
    """Return a lowercase ASCII directory-safe slug."""
    def clean(text: str) -> str:
        text = text.lower()
        text = re.sub(r"[^a-z0-9]+", "-", text)
        return text.strip("-")[:48].strip("-")

    slug = clean(value)
    if not slug and fallback:
        slug = clean(fallback)
    if not slug:
        raise ValueError("Could not derive an app directory name; pass app_name explicitly")
    return slug


def resolve_slug(title: str | None, package: str, override: str | None = None) -> str:
    if override:
        return slugify(override)

    def try_slug(text: str) -> str:
        try:
            return slugify(text)
        except ValueError:
            return ""

    if title:
        # Prefer the first brand-like token before punctuation (e.g. "BeReal. ..." -> "bereal").
        brand = re.split(r"[.!|:：\-–—/(（]", title, maxsplit=1)[0]
        slug = try_slug(brand) or try_slug(title)
        if slug:
            return slug
    return slugify(package, fallback=package)


def github_api(route: str, token: str, payload=None, method: str | None = None):
    data = None
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
    request = Request(
        "https://api.github.com/" + route,
        data=data,
        method=method or ("POST" if payload is not None else "GET"),
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
            "User-Agent": "apk_analy-ci",
            "X-GitHub-Api-Version": "2026-03-10",
        },
    )
    with urlopen(request, timeout=30) as response:
        raw = response.read()
        return json.loads(raw) if raw else None


def write_github_output(values: dict) -> None:
    output_path = os.environ.get("GITHUB_OUTPUT")
    if not output_path:
        return
    with open(output_path, "a", encoding="utf-8") as handle:
        for key, value in values.items():
            if isinstance(value, bool):
                value = "true" if value else "false"
            if isinstance(value, (dict, list)):
                value = json.dumps(value, ensure_ascii=False, separators=(",", ":"))
            text = str(value)
            if "\n" in text or "\r" in text:
                delimiter = f"EOF_{key}_{os.getpid()}"
                handle.write(f"{key}<<{delimiter}\n{text}\n{delimiter}\n")
            else:
                handle.write(f"{key}={text}\n")
