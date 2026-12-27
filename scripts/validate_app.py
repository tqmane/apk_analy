#!/usr/bin/env python3
"""Validate mandatory rules for one apps/<slug> LSPosed module."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import sys

FORBIDDEN_SUFFIXES = {".apk", ".apks", ".xapk", ".dex", ".so", ".jar", ".aab", ".keystore", ".jks"}
SOURCE_SUFFIXES = {".java", ".kt", ".kts", ".xml", ".prop", ".gradle", ".json"}
API_102_RE = re.compile(r"io\.github\.libxposed:api:102(?:\.0\.0)?\b")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("app_dir", help="Path like apps/<slug>")
    args = parser.parse_args()

    app_dir = Path(args.app_dir).resolve()
    errors: list[str] = []

    def fail(message: str) -> None:
        errors.append(message)

    app_json_path = app_dir / "app.json"
    if not app_json_path.is_file():
        print(f"ERROR: missing {app_json_path}", file=sys.stderr)
        return 1
    try:
        app_json = json.loads(app_json_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as error:
        print(f"ERROR: invalid app.json: {error}", file=sys.stderr)
        return 1

    required = [
        "build.gradle.kts",
        "src/main/AndroidManifest.xml",
        "src/main/resources/META-INF/xposed/module.prop",
        "src/main/resources/META-INF/xposed/java_init.list",
        "src/main/resources/META-INF/xposed/scope.list",
    ]
    for relative in required:
        if not (app_dir / relative).is_file():
            fail(f"missing required file: {relative}")

    build_gradle = app_dir / "build.gradle.kts"
    if build_gradle.is_file():
        build_text = build_gradle.read_text(encoding="utf-8")
        if not API_102_RE.search(build_text):
            fail("build.gradle.kts must declare compileOnly(\"io.github.libxposed:api:102.0.0\")")
        if not re.search(r"org\.luckypray:dexkit:", build_text):
            fail("build.gradle.kts must declare implementation(\"org.luckypray:dexkit:2.3.0\")")

    module_prop = app_dir / "src/main/resources/META-INF/xposed/module.prop"
    if module_prop.is_file():
        props = {}
        for line in module_prop.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                key, value = line.split("=", 1)
                props[key.strip()] = value.strip()
        if props.get("minApiVersion") != "102":
            fail("module.prop must set minApiVersion=102")
        if props.get("targetApiVersion") != "102":
            fail("module.prop must set targetApiVersion=102")
        if props.get("staticScope") != "true":
            fail("module.prop must set staticScope=true")

    package = str(app_json.get("package", "")).strip()
    scope_list = app_dir / "src/main/resources/META-INF/xposed/scope.list"
    if scope_list.is_file():
        scopes = [line.strip() for line in scope_list.read_text(encoding="utf-8").splitlines() if line.strip()]
        if package and package not in scopes:
            fail(f"scope.list must include target package {package}")

    java_init = app_dir / "src/main/resources/META-INF/xposed/java_init.list"
    if java_init.is_file():
        entries = [line.strip() for line in java_init.read_text(encoding="utf-8").splitlines() if line.strip()]
        if not entries:
            fail("java_init.list is empty")
        else:
            class_name = entries[0]
            class_path = class_name.replace(".", "/")
            java_file = app_dir / "src/main/java" / f"{class_path}.java"
            kotlin_file = app_dir / "src/main/kotlin" / f"{class_path}.kt"
            if not java_file.is_file() and not kotlin_file.is_file():
                fail(f"module class source not found for java_init.list entry: {class_name}")

    dexkit_imported = False
    for path in app_dir.rglob("*"):
        if not path.is_file():
            continue
        relative_parts = path.relative_to(app_dir).parts
        if any(part in {"build", ".gradle", "analysis"} for part in relative_parts):
            continue
        if path.suffix.lower() in FORBIDDEN_SUFFIXES:
            fail(f"binary dump must not be committed in app directory: {path.relative_to(app_dir)}")
        if path.name in {"app.json", "README.md"}:
            continue
        if path.suffix.lower() in SOURCE_SUFFIXES and path != build_gradle:
            text = path.read_text(encoding="utf-8", errors="ignore")
            if path.suffix.lower() in {".java", ".kt"} and re.search(
                r"^\s*import\s+org\.luckypray\.dexkit\.", text, re.M
            ):
                dexkit_imported = True
    if not dexkit_imported:
        fail("source must use DexKit (import org.luckypray.dexkit.*) for dynamic resolution")

    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1
    print(f"OK: {app_dir.name} follows API 102 / DexKit / no-binary-dump rules")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
