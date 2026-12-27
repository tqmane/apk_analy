#!/usr/bin/env python3
"""Validate mandatory rules for the unified :app LSPosed module and registered apps/<slug> targets."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
from scaffold_app import UNIFIED_MODULE_CLASS, UNIFIED_NAMESPACE, java_identifier

FORBIDDEN_SUFFIXES = {".apk", ".apks", ".xapk", ".dex", ".so", ".jar", ".aab", ".keystore", ".jks"}
API_102_RE = re.compile(r"io\.github\.libxposed:api:102(?:\.0\.0)?\b")
DEXKIT_IMPORT_RE = re.compile(r"^\s*import\s+org\.luckypray\.dexkit\.", re.M)


def resolve_repo_and_slug(target: str | None, repo_root_arg: str | None) -> tuple[Path, str | None]:
    if repo_root_arg:
        repo = Path(repo_root_arg).resolve()
    else:
        repo = Path(__file__).resolve().parents[1]

    if not target:
        return repo, None

    candidate = Path(target)
    if candidate.exists():
        resolved = candidate.resolve()
        if (resolved / "app.json").is_file() or resolved.parent.name == "apps":
            if not repo_root_arg:
                repo = resolved.parents[1]
            return repo, resolved.name
        if (resolved / "app" / "build.gradle.kts").is_file():
            return resolved, None

    slug = target.strip().strip("/")
    if slug.startswith("apps/"):
        slug = slug.split("/", 1)[1]
    return repo, slug


def has_dexkit_import(directory: Path) -> bool:
    if not directory.is_dir():
        return False
    for path in directory.rglob("*"):
        if path.is_file() and path.suffix.lower() in {".java", ".kt"}:
            text = path.read_text(encoding="utf-8", errors="ignore")
            if DEXKIT_IMPORT_RE.search(text):
                return True
    return False


def find_class_source(module_dir: Path, fqcn: str) -> Path | None:
    rel = fqcn.replace(".", "/")
    for root, ext in (("src/main/java", ".java"), ("src/main/kotlin", ".kt")):
        path = module_dir / root / f"{rel}{ext}"
        if path.is_file():
            return path
    return None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "target",
        nargs="?",
        default="",
        help="Optional app path (apps/<slug>) or slug to require per-app DexKit implementation",
    )
    parser.add_argument("--repo-root", default="", help="Optional repository root override")
    parser.add_argument("--slug", default="", help="Explicit app slug to validate")
    args = parser.parse_args()

    repo, focus_slug = resolve_repo_and_slug(args.slug or args.target or None, args.repo_root or None)
    module_dir = repo / "app"
    apps_dir = repo / "apps"
    errors: list[str] = []

    def fail(message: str) -> None:
        errors.append(message)

    if apps_dir.is_dir():
        for stray_gradle in sorted(apps_dir.glob("*/build.gradle*")):
            fail(
                f"per-app Gradle module is forbidden ({stray_gradle.relative_to(repo)}); "
                "all hooks must live in the unified :app module"
            )

    required = [
        "build.gradle.kts",
        "src/main/AndroidManifest.xml",
        "src/main/resources/META-INF/xposed/module.prop",
        "src/main/resources/META-INF/xposed/java_init.list",
        "src/main/resources/META-INF/xposed/scope.list",
        "src/main/java/dev/tqmane/apkanaly/AppHookHandler.java",
        "src/main/java/dev/tqmane/apkanaly/AppHookRegistry.java",
    ]
    for relative in required:
        if not (module_dir / relative).is_file():
            fail(f"missing required unified module file: app/{relative}")

    build_gradle = module_dir / "build.gradle.kts"
    if build_gradle.is_file():
        build_text = build_gradle.read_text(encoding="utf-8")
        if not API_102_RE.search(build_text):
            fail('app/build.gradle.kts must declare compileOnly("io.github.libxposed:api:102.0.0")')
        if not re.search(r"org\.luckypray:dexkit:", build_text):
            fail('app/build.gradle.kts must declare implementation("org.luckypray:dexkit:2.3.0")')

    module_prop = module_dir / "src/main/resources/META-INF/xposed/module.prop"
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

    java_init = module_dir / "src/main/resources/META-INF/xposed/java_init.list"
    if java_init.is_file():
        entries = [line.strip() for line in java_init.read_text(encoding="utf-8").splitlines() if line.strip()]
        if entries != [UNIFIED_MODULE_CLASS]:
            fail(f"java_init.list must contain exactly {UNIFIED_MODULE_CLASS} (got {entries})")
        elif find_class_source(module_dir, UNIFIED_MODULE_CLASS) is None:
            fail(f"module class source not found for java_init.list entry: {UNIFIED_MODULE_CLASS}")

    scopes: set[str] = set()
    scope_list = module_dir / "src/main/resources/META-INF/xposed/scope.list"
    if scope_list.is_file():
        scopes = {
            line.strip()
            for line in scope_list.read_text(encoding="utf-8").splitlines()
            if line.strip() and not line.lstrip().startswith("#")
        }

    registry_text = ""
    registry_file = module_dir / "src/main/java/dev/tqmane/apkanaly/AppHookRegistry.java"
    if registry_file.is_file():
        registry_text = registry_file.read_text(encoding="utf-8")

    for scan_root in (module_dir, apps_dir):
        if not scan_root.is_dir():
            continue
        for path in scan_root.rglob("*"):
            if not path.is_file():
                continue
            rel_parts = path.relative_to(repo).parts
            if any(part in {"build", ".gradle", "analysis"} for part in rel_parts):
                continue
            if path.suffix.lower() in FORBIDDEN_SUFFIXES:
                fail(f"binary dump must not be committed: {path.relative_to(repo)}")

    if not has_dexkit_import(module_dir / "src/main"):
        fail("unified module source must use DexKit (import org.luckypray.dexkit.*) for dynamic resolution")

    app_json_paths = sorted(apps_dir.glob("*/app.json")) if apps_dir.is_dir() else []
    if focus_slug:
        focus_app_json = apps_dir / focus_slug / "app.json"
        if not focus_app_json.is_file():
            print(f"ERROR: missing {focus_app_json}", file=sys.stderr)
            return 1

    for app_json_path in app_json_paths:
        slug = app_json_path.parent.name
        try:
            app_json = json.loads(app_json_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as error:
            fail(f"invalid apps/{slug}/app.json: {error}")
            continue

        package = str(app_json.get("package", "")).strip()
        if not package:
            fail(f"apps/{slug}/app.json is missing package")
        elif package not in scopes:
            fail(f"scope.list must include target package {package} for {slug}")

        pkg_segment, class_base = java_identifier(slug)
        default_handler = f"{UNIFIED_NAMESPACE}.apps.{pkg_segment}.{class_base}Handler"
        handler_class = str(app_json.get("handler_class") or default_handler).strip()
        if find_class_source(module_dir, handler_class) is None:
            fail(f"handler class source not found for {slug}: {handler_class}")
        if registry_text and handler_class not in registry_text:
            fail(f"AppHookRegistry.java must register {handler_class} for {slug}")

        require_app_dexkit = (slug == focus_slug) or (str(app_json.get("status", "")) == "complete")
        if require_app_dexkit:
            handler_pkg = handler_class.rsplit(".", 1)[0]
            rel_pkg = handler_pkg.replace(".", "/")
            java_pkg_dir = module_dir / "src/main/java" / rel_pkg
            kt_pkg_dir = module_dir / "src/main/kotlin" / rel_pkg
            if not (has_dexkit_import(java_pkg_dir) or has_dexkit_import(kt_pkg_dir)):
                fail(
                    f"source for {slug} ({rel_pkg}) must use DexKit "
                    "(import org.luckypray.dexkit.*) for dynamic resolution"
                )

    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1

    label = f"unified :app ({focus_slug})" if focus_slug else "unified :app"
    print(f"OK: {label} follows API 102 / DexKit / single-module / no-binary-dump rules")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
