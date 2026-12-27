# apk_analy agent and contributor rules

## Repository layout

- **Single unified LSPosed module (`:app`)**:
  - `app/build.gradle.kts` and `app/src/main/` build **one** unified LSPosed APK (`dev.tqmane.apkanaly`) supporting all registered target apps.
  - `dev.tqmane.apkanaly.ApkAnalyModule` is the sole `XposedModule` entry point listed in `META-INF/xposed/java_init.list`.
  - `dev.tqmane.apkanaly.AppHookRegistry` maps target packages and slugs to per-app `AppHookHandler` implementations under `app/src/main/java/dev/tqmane/apkanaly/apps/<segment>/`.
  - `app/src/main/resources/META-INF/xposed/scope.list` lists all supported target packages across every registered app.
  - Do **not** create per-app `apps/<slug>/build.gradle.kts` subprojects.
- **Per-app metadata & resumable analysis state (`apps/<app-slug>/`)**:
  - `apps/<app-slug>/app.json` stores app identity, handler class, latest analyzed version, and the user prompt.
  - `apps/<app-slug>/README.md` documents app-specific hooks and prompt notes.
  - `apps/<app-slug>/analysis/` stores resumable analysis state, input, progress notes, and the `DONE` completion marker.
- `scripts/` contains CI helpers (target resolution, APK download, unified scaffolding, validation, continuation, and `emulator_test.sh`). `tests/` contains offline unit tests for those helpers.

## Mandatory module rules

1. **Single unified module + non-destructive updates.**
   - Keep all app hooks inside `:app` under `dev.tqmane.apkanaly.apps.<segment>.*`, implementing `AppHookHandler`.
   - Never remove or break existing entries for other apps in `AppHookRegistry.java`, `META-INF/xposed/scope.list`, or other `dev.tqmane.apkanaly.apps.*` packages.
2. **libxposed API 102 is mandatory.**
   - `app/build.gradle.kts` must use `compileOnly("io.github.libxposed:api:102.0.0")`.
   - `app/src/main/resources/META-INF/xposed/module.prop` must contain:
     ```
     minApiVersion=102
     targetApiVersion=102
     staticScope=true
     ```
   - `META-INF/xposed/java_init.list` must point to `dev.tqmane.apkanaly.ApkAnalyModule`.
3. **DexKit is mandatory (including arm64 emulator verification).**
   - Keep `implementation("org.luckypray:dexkit:2.3.0")` in `app/build.gradle.kts`.
   - Every app handler package (`dev.tqmane.apkanaly.apps.<segment>`) must use `org.luckypray.dexkit.DexKitBridge` (via `DexKitLoader` or direct `DexKitBridge`) to dynamically resolve obfuscated classes, methods, and fields at runtime, closing the bridge after resolving.
   - Override `AppHookHandler.verifyDexKitResolution(DexKitBridge)` so CI's arm64 Android Emulator instrumented test (`ApkAnalyEmulatorTest`) verifies symbol resolution against the installed target APK.
4. **Direct hooks on obfuscated classes are forbidden.**
   - Do not hardcode obfuscated class/method names in hook code (`Class.forName("a.b.c")`, string-literal `hook(...)`, etc.).
   - Resolve obfuscated targets dynamically at runtime with DexKit from stable anchors, method/field signatures, call graphs, or structural matching, then hook the resolved handles. Keep version-specific symbol data under a `symbols/` subpackage or JSON asset and fail gracefully when resolution is partial.
   - Hooking stable non-obfuscated framework/app APIs directly is fine.
5. **No binary dumps in the repository.**
   - Keep APK, DEX, SO, JAR, decompiled trees, and temporary scripts outside `app/` and `apps/` (CI uses `/tmp/apk_analy`). Do not commit `.apk`, `.dex`, `.so`, `.jar`, keystores, or credentials.
6. **Resumable work.**
   - Update `apps/<slug>/analysis/progress.json` and source files incrementally. Do not rely only on conversation memory.
   - Do not run `git commit`, `git push`, `git reset`, or branch operations during analysis; CI checkpoints the working tree automatically.
   - Create `apps/<slug>/analysis/DONE` only after `:app` builds, passes tests, and matches the request.

## Validation

```sh
python3 scripts/validate_app.py
python3 scripts/validate_app.py apps/<slug>
./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:testDebugUnitTest
python3 -m unittest discover -s tests -v
```

`validate_app.py` enforces the single-module layout, API 102, DexKit dependency/imports, no binary dumps, and consistent `scope.list` / `AppHookRegistry` registration. CI subsequently boots an Android Emulator (`ubuntu-24.04` KVM + `google_apis;x86_64` with `arm64-v8a` `libndk_translation`) and runs `scripts/emulator_test.sh`.
