#!/usr/bin/env python3
"""Register or update an app target inside the single unified :app LSPosed module and apps/<slug> metadata."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common

UNIFIED_NAMESPACE = "dev.tqmane.apkanaly"
UNIFIED_MODULE_CLASS = f"{UNIFIED_NAMESPACE}.ApkAnalyModule"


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
    class_base = "".join(part[:1].upper() + part[1:] for part in words) or "App"
    if class_base[0].isdigit():
        class_base = "App" + class_base
    return segment, class_base


def write_if_missing(path: Path, text: str) -> None:
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


def unified_build_gradle() -> str:
    return '''plugins {
    id("com.android.application")
}

val arm64Only = providers.gradleProperty("arm64Only")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)

android {
    namespace = "dev.tqmane.apkanaly"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.tqmane.apkanaly"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        if (arm64Only.get()) {
            ndk {
                abiFilters.add("arm64-v8a")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Mandatory: libxposed API 102 and DexKit for dynamic symbol resolution.
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("org.luckypray:dexkit:2.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("io.github.libxposed:api:102.0.0")

    androidTestImplementation("io.github.libxposed:api:102.0.0")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
}
'''


def unified_manifest_xml() -> str:
    return '''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application
        android:allowBackup="false"
        android:hasCode="true"
        android:label="apk_analy" />
</manifest>
'''


def unified_handler_interface_java() -> str:
    return '''package dev.tqmane.apkanaly;

import org.luckypray.dexkit.DexKitBridge;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Per-app hook handler registered inside the unified apk_analy LSPosed module. */
public interface AppHookHandler {
    String slug();

    String targetPackage();

    void onPackageLoaded(XposedModule module, XposedModuleInterface.PackageLoadedParam param) throws Throwable;

    default boolean verifyDexKitResolution(DexKitBridge bridge) throws Throwable {
        return bridge != null && bridge.getDexNum() > 0;
    }
}
'''


def unified_module_java() -> str:
    return '''package dev.tqmane.apkanaly;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.File;
import java.net.URL;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.tqmane.apkanaly.common.DexKitLoader;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Unified libxposed API 102 entry point dispatching hooks for all registered target apps. */
public final class ApkAnalyModule extends XposedModule {
    public static final String TAG = "ApkAnalyUnifiedModule";
    private final Set<String> initializedPackages = ConcurrentHashMap.newKeySet();

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        String packageName = param.getPackageName();
        AppHookHandler handler = AppHookRegistry.findByPackage(packageName);
        if (handler == null || !initializedPackages.add(packageName)) {
            return;
        }
        try {
            DexKitLoader.ensureLoaded(resolveModuleApkPath(), param.getApplicationInfo());
            Log.i(TAG, "Initializing hooks for " + packageName + " (" + handler.slug() + ")");
            handler.onPackageLoaded(this, param);
        } catch (Throwable throwable) {
            Log.e(TAG, "Failed to initialize hooks for " + packageName, throwable);
        }
    }

    private String resolveModuleApkPath() {
        try {
            ApplicationInfo moduleInfo = getModuleApplicationInfo();
            if (moduleInfo != null && moduleInfo.sourceDir != null) {
                return moduleInfo.sourceDir;
            }
        } catch (Throwable ignored) {
        }
        try {
            URL location = ApkAnalyModule.class.getProtectionDomain().getCodeSource().getLocation();
            if (location != null) {
                if ("file".equals(location.getProtocol())) {
                    return new File(location.toURI()).getAbsolutePath();
                }
                return location.getPath();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
'''


def unified_dexkit_loader_java() -> str:
    return '''package dev.tqmane.apkanaly.common;

import android.annotation.SuppressLint;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Log;

import org.luckypray.dexkit.DexKitBridge;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Shared native library loader and DexKitBridge factory for the unified LSPosed module. */
public final class DexKitLoader {
    private static final String TAG = "ApkAnalyDexKit";
    private static final Object LOCK = new Object();
    private static volatile boolean loaded;

    private DexKitLoader() {
    }

    public static boolean ensureLoaded(String moduleApkPath, ApplicationInfo targetAppInfo) {
        if (loaded) {
            return true;
        }
        synchronized (LOCK) {
            if (loaded) {
                return true;
            }
            try {
                System.loadLibrary("dexkit");
                loaded = true;
                Log.i(TAG, "Loaded libdexkit via System.loadLibrary");
                return true;
            } catch (Throwable first) {
                Log.w(TAG, "System.loadLibrary(dexkit) failed; trying module APK extraction", first);
            }
            if (extractAndLoad(moduleApkPath, targetAppInfo)) {
                loaded = true;
                return true;
            }
            return false;
        }
    }

    public static DexKitBridge open(ClassLoader loader) {
        return DexKitBridge.create(loader, true);
    }

    public static DexKitBridge open(String apkPath) {
        return DexKitBridge.create(apkPath);
    }

    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private static boolean extractAndLoad(String moduleApkPath, ApplicationInfo targetAppInfo) {
        if (moduleApkPath == null || moduleApkPath.isEmpty()
                || targetAppInfo == null || targetAppInfo.dataDir == null) {
            return false;
        }
        try (ZipFile zip = new ZipFile(moduleApkPath)) {
            String entryName = findEntry(zip);
            if (entryName == null) {
                return false;
            }
            String[] parts = entryName.split("/");
            if (parts.length < 3) {
                return false;
            }
            String abi = parts[1];
            File outDir = new File(new File(targetAppInfo.dataDir, "cache"), "apkanaly-dexkit/" + abi);
            if (!outDir.isDirectory() && !outDir.mkdirs()) {
                return false;
            }
            File outFile = new File(outDir, "libdexkit.so");
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                return false;
            }
            if (!outFile.isFile() || outFile.length() != entry.getSize()) {
                try (InputStream in = zip.getInputStream(entry);
                     OutputStream out = new FileOutputStream(outFile)) {
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            System.load(outFile.getAbsolutePath());
            return true;
        } catch (Throwable throwable) {
            Log.e(TAG, "Unable to extract and load libdexkit", throwable);
            return false;
        }
    }

    private static String findEntry(ZipFile zip) {
        for (String abi : Build.SUPPORTED_ABIS) {
            String name = "lib/" + abi + "/libdexkit.so";
            if (zip.getEntry(name) != null) {
                return name;
            }
        }
        for (String abi : new String[]{"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}) {
            String name = "lib/" + abi + "/libdexkit.so";
            if (zip.getEntry(name) != null) {
                return name;
            }
        }
        return null;
    }
}
'''


def per_app_handler_java(handler_pkg: str, handler_simple: str, slug: str, package: str) -> str:
    return f'''package {handler_pkg};

import android.util.Log;

import dev.tqmane.apkanaly.AppHookHandler;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Per-app hook handler for {package} inside the unified apk_analy module. */
public final class {handler_simple} implements AppHookHandler {{
    private static final String TAG = "ApkAnaly:{slug}";
    private static final String TARGET_PACKAGE = "{package}";

    @Override
    public String slug() {{
        return "{slug}";
    }}

    @Override
    public String targetPackage() {{
        return TARGET_PACKAGE;
    }}

    @Override
    public void onPackageLoaded(XposedModule module, XposedModuleInterface.PackageLoadedParam param) {{
        Log.i(TAG, "Loaded unified module handler for " + param.getPackageName());
        // Add hooks here. Resolve obfuscated targets dynamically with DexKit (org.luckypray.dexkit.DexKitBridge).
    }}
}}
'''


def render_registry_java(handler_classes: list[str]) -> str:
    entries = ",\n".join(f"            new {cls}()" for cls in handler_classes)
    if entries:
        body = f"\n{entries}\n    "
    else:
        body = "\n            // Managed automatically by scripts/scaffold_app.py (sorted by slug).\n    "
    return f'''package dev.tqmane.apkanaly;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Registry of all per-app hook handlers bundled into the single apk_analy module. */
public final class AppHookRegistry {{
    private static final List<AppHookHandler> HANDLERS = Collections.unmodifiableList(Arrays.<AppHookHandler>asList({body}));

    private AppHookRegistry() {{
    }}

    public static List<AppHookHandler> handlers() {{
        return HANDLERS;
    }}

    public static AppHookHandler findByPackage(String packageName) {{
        if (packageName == null || packageName.isEmpty()) {{
            return null;
        }}
        for (AppHookHandler handler : HANDLERS) {{
            if (packageName.equals(handler.targetPackage())) {{
                return handler;
            }}
        }}
        return null;
    }}

    public static AppHookHandler findBySlug(String slug) {{
        if (slug == null || slug.isEmpty()) {{
            return null;
        }}
        for (AppHookHandler handler : HANDLERS) {{
            if (slug.equals(handler.slug())) {{
                return handler;
            }}
        }}
        return null;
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


def ensure_unified_module_skeleton(repo: Path) -> Path:
    module_dir = repo / "app"
    write_if_missing(module_dir / "build.gradle.kts", unified_build_gradle())
    write_if_missing(module_dir / "src/main/AndroidManifest.xml", unified_manifest_xml())
    write_if_missing(
        module_dir / "src/main/resources/META-INF/xposed/module.prop",
        "minApiVersion=102\ntargetApiVersion=102\nstaticScope=true\n",
    )
    write_if_missing(
        module_dir / "src/main/resources/META-INF/xposed/java_init.list",
        UNIFIED_MODULE_CLASS + "\n",
    )
    write_if_missing(
        module_dir / "src/main/java/dev/tqmane/apkanaly/AppHookHandler.java",
        unified_handler_interface_java(),
    )
    write_if_missing(
        module_dir / "src/main/java/dev/tqmane/apkanaly/ApkAnalyModule.java",
        unified_module_java(),
    )
    write_if_missing(
        module_dir / "src/main/java/dev/tqmane/apkanaly/common/DexKitLoader.java",
        unified_dexkit_loader_java(),
    )
    return module_dir


def handler_source_exists(module_dir: Path, handler_class: str) -> bool:
    rel = handler_class.replace(".", "/")
    return (
        (module_dir / "src/main/java" / f"{rel}.java").is_file()
        or (module_dir / "src/main/kotlin" / f"{rel}.kt").is_file()
    )


def sync_unified_registry_and_scope(repo: Path) -> None:
    module_dir = repo / "app"
    apps_dir = repo / "apps"
    packages: list[str] = []
    seen_packages: set[str] = set()
    handler_classes: list[str] = []
    seen_handlers: set[str] = set()

    if apps_dir.is_dir():
        for app_json_path in sorted(apps_dir.glob("*/app.json")):
            data = read_json(app_json_path, {})
            if not isinstance(data, dict):
                continue
            slug = app_json_path.parent.name
            pkg = str(data.get("package", "")).strip()
            if pkg and pkg not in seen_packages:
                seen_packages.add(pkg)
                packages.append(pkg)
            pkg_segment, class_base = java_identifier(slug)
            default_handler = f"{UNIFIED_NAMESPACE}.apps.{pkg_segment}.{class_base}Handler"
            handler_cls = str(data.get("handler_class") or default_handler).strip()
            if handler_cls and handler_cls not in seen_handlers and handler_source_exists(module_dir, handler_cls):
                seen_handlers.add(handler_cls)
                handler_classes.append(handler_cls)

    scope_path = module_dir / "src/main/resources/META-INF/xposed/scope.list"
    scope_path.parent.mkdir(parents=True, exist_ok=True)
    scope_text = ("\n".join(sorted(packages)) + "\n") if packages else ""
    scope_path.write_text(scope_text, encoding="utf-8")

    registry_path = module_dir / "src/main/java/dev/tqmane/apkanaly/AppHookRegistry.java"
    registry_path.parent.mkdir(parents=True, exist_ok=True)
    registry_path.write_text(render_registry_java(handler_classes), encoding="utf-8")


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
    module_dir = ensure_unified_module_skeleton(repo)
    app_dir = repo / "apps" / args.slug
    analysis_dir = app_dir / "analysis"
    existed = (app_dir / "app.json").exists()
    if args.updated <= 0:
        args.updated = int(time.time())

    pkg_segment, class_base = java_identifier(args.slug)
    handler_pkg = f"{UNIFIED_NAMESPACE}.apps.{pkg_segment}"
    handler_simple = f"{class_base}Handler"
    handler_class = f"{handler_pkg}.{handler_simple}"
    handler_rel_dir = f"app/src/main/java/{handler_pkg.replace('.', '/')}"
    timestamp = now_iso()

    app_dir.mkdir(parents=True, exist_ok=True)
    analysis_dir.mkdir(parents=True, exist_ok=True)

    handler_java_path = repo / handler_rel_dir / f"{handler_simple}.java"
    write_if_missing(
        handler_java_path,
        per_app_handler_java(handler_pkg, handler_simple, args.slug, args.package),
    )

    write_if_missing(
        app_dir / "README.md",
        f"# {args.title}\n\n"
        f"- Package: `{args.package}`\n"
        f"- Google Play: {args.play_url}\n"
        f"- Unified module: `:app` (`{UNIFIED_MODULE_CLASS}`)\n"
        f"- Handler class: `{handler_class}`\n"
        f"- Source directory: `{handler_rel_dir}`\n\n"
        f"## Prompt\n\n{args.prompt}\n\n"
        f"## Build\n\n```sh\n./gradlew :app:assembleDebug :app:lintDebug\n```\n",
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
            "module_class": UNIFIED_MODULE_CLASS,
            "handler_class": handler_class,
            "source_dir": handler_rel_dir,
            "status": "in_progress",
            "created_at": timestamp,
        }
    else:
        app_json.setdefault("name", args.title)
        app_json.setdefault("slug", args.slug)
        app_json.setdefault("package", args.package)
        app_json["play_url"] = args.play_url
        app_json["prompt"] = args.prompt
        app_json["module_class"] = UNIFIED_MODULE_CLASS
        app_json.setdefault("handler_class", handler_class)
        app_json.setdefault("source_dir", handler_rel_dir)
        app_json.setdefault("version", args.version)
        app_json.setdefault("version_code", str(args.version_code))
        app_json.setdefault("updated", args.updated)
        app_json["status"] = "in_progress"
    app_json["updated_at"] = timestamp
    app_json_path.write_text(json.dumps(app_json, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    sync_unified_registry_and_scope(repo)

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
        "module_dir": "app",
        "module_class": UNIFIED_MODULE_CLASS,
        "handler_class": app_json.get("handler_class", handler_class),
        "handler_source_dir": app_json.get("source_dir", handler_rel_dir),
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
                f"Implement dynamic DexKit symbol resolver and requested hooks under {handler_rel_dir}",
                "Override verifyDexKitResolution(DexKitBridge) on the AppHookHandler",
                f"Run validate_app.py apps/{args.slug} and Gradle :app build/tests",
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
            "module_dir": str(module_dir.relative_to(repo)),
            "module_class": UNIFIED_MODULE_CLASS,
            "handler_class": handler_class,
            "handler_source_dir": handler_rel_dir,
            "namespace": UNIFIED_NAMESPACE,
        }
    )
    print(
        json.dumps(
            {
                "app_dir": str(app_dir),
                "module_dir": str(module_dir),
                "module_class": UNIFIED_MODULE_CLASS,
                "handler_class": handler_class,
                "handler_source_dir": handler_rel_dir,
                "existed": existed,
            }
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
