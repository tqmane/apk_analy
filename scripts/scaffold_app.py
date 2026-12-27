#!/usr/bin/env python3
"""Create or update an apps/<slug> LSPosed module scaffold and resumable analysis state."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import sys
import time
from xml.sax.saxutils import escape

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common


def now_iso() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def java_identifier(slug: str) -> tuple[str, str]:
    segment = re.sub(r"[^a-z0-9_]", "_", slug.lower().replace("-", "_"))
    segment = re.sub(r"_+", "_", segment).strip("_")
    if not segment:
        segment = "app"
    if segment[0].isdigit():
        segment = "app_" + segment
    words = [part for part in re.split(r"[^A-Za-z0-9]+", slug) if part]
    class_name = "".join(part[:1].upper() + part[1:] for part in words) or "App"
    if class_name[0].isdigit():
        class_name = "App" + class_name
    return segment, class_name + "Module"


def write_if_missing(path: Path, text: str) -> None:
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


def build_gradle(namespace: str) -> str:
    return f'''plugins {{
    id("com.android.application")
}}

android {{
    namespace = "{namespace}"
    compileSdk = 37

    defaultConfig {{
        applicationId = "{namespace}"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }}

    compileOptions {{
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }}
}}

dependencies {{
    // Mandatory: libxposed API 102 and DexKit for dynamic symbol resolution.
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("org.luckypray:dexkit:2.3.0")
}}
'''


def module_java(pkg: str, class_name: str, package: str) -> str:
    return f'''package {pkg};

import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** libxposed API 102 entry point for {package}. */
public final class {class_name} extends XposedModule {{
    private static final String TAG = "ApkAnaly";
    private static final String TARGET_PACKAGE = "{package}";

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {{
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {{
            return;
        }}
        Log.i(TAG, "Loaded module for " + param.getPackageName());
        // Add hooks here. Resolve obfuscated targets dynamically with DexKit.
    }}
}}
'''


def read_json(path: Path, default):
    if not path.exists():
        return default
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return default


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--slug", required=True)
    parser.add_argument("--title", required=True)
    parser.add_argument("--package", required=True)
    parser.add_argument("--play-url", required=True)
    parser.add_argument("--target", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--version-code", required=True)
    parser.add_argument("--updated", type=int, default=0)
    parser.add_argument("--prompt", required=True)
    parser.add_argument("--issue-number", default="")
    parser.add_argument("--attempt", type=int, default=1)
    parser.add_argument("--max-attempts", type=int, default=8)
    parser.add_argument("--run-id", default="")
    parser.add_argument("--run-url", default="")
    parser.add_argument("--resume", action="store_true", help="Keep existing progress on this branch")
    args = parser.parse_args()

    repo = Path(args.repo_root).resolve()
    app_dir = repo / "apps" / args.slug
    analysis_dir = app_dir / "analysis"
    existed = app_dir.exists()
    if args.updated <= 0:
        args.updated = int(time.time())
    pkg_segment, class_name = java_identifier(args.slug)
    namespace = f"dev.tqmane.apkanaly.{pkg_segment}"
    module_class = f"{namespace}.{class_name}"
    timestamp = now_iso()

    app_dir.mkdir(parents=True, exist_ok=True)
    analysis_dir.mkdir(parents=True, exist_ok=True)

    # Source scaffold: only created for a new app; existing modules are updated by the agent.
    write_if_missing(app_dir / "build.gradle.kts", build_gradle(namespace))
    write_if_missing(
        app_dir / "src/main/AndroidManifest.xml",
        f'''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application
        android:allowBackup="false"
        android:hasCode="true"
        android:label="{escape(args.title)}" />
</manifest>
''',
    )
    java_path = app_dir / "src/main/java" / namespace.replace(".", "/") / f"{class_name}.java"
    write_if_missing(java_path, module_java(namespace, class_name, args.package))
    write_if_missing(
        app_dir / "src/main/resources/META-INF/xposed/module.prop",
        "minApiVersion=102\ntargetApiVersion=102\nstaticScope=true\n",
    )
    write_if_missing(
        app_dir / "src/main/resources/META-INF/xposed/java_init.list",
        module_class + "\n",
    )
    write_if_missing(
        app_dir / "src/main/resources/META-INF/xposed/scope.list",
        args.package + "\n",
    )
    write_if_missing(
        app_dir / "README.md",
        f"# {args.title}\n\n"
        f"- Package: `{args.package}`\n"
        f"- Google Play: {args.play_url}\n"
        f"- Module class: `{module_class}`\n\n"
        f"## Prompt\n\n{args.prompt}\n\n"
        f"## Build\n\n```sh\n./gradlew :apps:{args.slug}:assembleDebug\n```\n",
    )

    app_json_path = app_dir / "app.json"
    app_json = read_json(app_json_path, {})
    if not existed:
        app_json = {
            "name": args.title,
            "slug": args.slug,
            "package": args.package,
            "play_url": args.play_url,
            "version": args.version,
            "version_code": str(args.version_code),
            "updated": args.updated,
            "prompt": args.prompt,
            "module_class": module_class,
            "status": "in_progress",
            "created_at": timestamp,
        }
    else:
        app_json.setdefault("name", args.title)
        app_json.setdefault("slug", args.slug)
        app_json.setdefault("package", args.package)
        app_json["play_url"] = args.play_url
        app_json["prompt"] = args.prompt
        app_json.setdefault("module_class", module_class)
        app_json.setdefault("version", args.version)
        app_json.setdefault("version_code", str(args.version_code))
        app_json.setdefault("updated", args.updated)
        app_json["status"] = "in_progress"
    app_json["updated_at"] = timestamp
    app_json_path.write_text(json.dumps(app_json, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    input_json = {
        "slug": args.slug,
        "name": app_json.get("name", args.title),
        "prompt": args.prompt,
        "target": args.target,
        "package": args.package,
        "play_url": args.play_url,
        "target_version": args.version,
        "target_version_code": str(args.version_code),
        "play_updated": args.updated,
        "issue_number": args.issue_number,
        "analysis_paths": {
            "base_apk": "/tmp/apk_analy/base.apk",
            "dex_dir": "/tmp/apk_analy/dex",
            "splits_dir": "/tmp/apk_analy/splits",
            "jadx_dir": "/tmp/apk_analy/jadx",
            "apk_info": "/tmp/apk_analy/apk-info.json",
        },
    }
    (analysis_dir / "input.json").write_text(
        json.dumps(input_json, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )

    progress_path = analysis_dir / "progress.json"
    if not args.resume:
        progress = {
            "version": args.version,
            "phase": "analysis",
            "summary": "",
            "findings": [],
            "resolved_symbols": {},
            "implemented_hooks": [],
            "next_steps": [
                "Inspect APK/jadx output in /tmp/apk_analy",
                "Implement dynamic symbol resolver and requested hooks",
                "Run validate_app.py and Gradle build",
                "Create analysis/DONE and analysis/summary.md",
            ],
        }
        progress_path.write_text(json.dumps(progress, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for stale in ("DONE", "summary.md"):
            stale_path = analysis_dir / stale
            if stale_path.exists():
                stale_path.unlink()
    elif not progress_path.exists():
        progress_path.write_text(
            json.dumps({"version": args.version, "phase": "analysis", "next_steps": []}, ensure_ascii=False, indent=2)
            + "\n",
            encoding="utf-8",
        )

    state_path = analysis_dir / "state.json"
    previous_state = read_json(state_path, {}) if args.resume else {}
    started_at = previous_state.get("started_at", timestamp) if args.resume else timestamp
    state = {
        "status": "in_progress",
        "app_slug": args.slug,
        "attempt": args.attempt,
        "max_attempts": args.max_attempts,
        "target": args.target,
        "package": args.package,
        "play_url": args.play_url,
        "target_version": args.version,
        "target_version_code": str(args.version_code),
        "play_updated": args.updated,
        "prompt": args.prompt,
        "issue_number": args.issue_number,
        "workflow_run_id": args.run_id,
        "run_url": args.run_url,
        "started_at": started_at,
        "updated_at": timestamp,
        "completed_at": previous_state.get("completed_at") if args.resume else None,
        "last_agent_outcome": previous_state.get("last_agent_outcome") if args.resume else None,
        "last_build_ok": previous_state.get("last_build_ok") if args.resume else None,
        "last_error": None,
    }
    state_path.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    log_path = analysis_dir / "run-log.md"
    if not log_path.exists() or not args.resume:
        log_path.write_text("# Analysis run log\n\n", encoding="utf-8")
    with log_path.open("a", encoding="utf-8") as handle:
        handle.write(
            f"- {timestamp} attempt {args.attempt}/{args.max_attempts} "
            f"(version `{args.version}`, code `{args.version_code}`, run `{args.run_id}`)\n"
        )

    common.write_github_output(
        {
            "app_dir": str(app_dir.relative_to(repo)),
            "module_class": module_class,
            "namespace": namespace,
        }
    )
    print(json.dumps({"app_dir": str(app_dir), "module_class": module_class, "existed": existed}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
