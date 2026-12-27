# apk_analy agent and contributor rules

## Repository layout

- `apps/<app-slug>/` is one app's LSPosed module. The directory name is the app slug used by CI.
  - `apps/<app-slug>/build.gradle.kts` and `src/main/` contain the module source.
  - `apps/<app-slug>/app.json` stores app identity, the latest analyzed version, and the original prompt.
  - `apps/<app-slug>/analysis/` stores resumable analysis state, input, progress notes, and completion marker.
- Root Gradle dynamically includes every `apps/<slug>` with a `build.gradle.kts`.
- Build one app with `./gradlew :apps:<slug>:assembleDebug` (or `:apps:<slug>:lintDebug`).
- `scripts/` contains CI helpers. `tests/` contains offline unit tests for those helpers.

## Mandatory module rules

1. **libxposed API 102 is mandatory.**
   - `build.gradle.kts` must use `compileOnly("io.github.libxposed:api:102.0.0")`.
   - `src/main/resources/META-INF/xposed/module.prop` must contain:
     ```
     minApiVersion=102
     targetApiVersion=102
     staticScope=true
     ```
   - Keep `META-INF/xposed/java_init.list` and `scope.list` consistent with the module class and target package.
2. **DexKit is mandatory.**
   - Add `implementation("org.luckypray:dexkit:2.3.0")` to the app module's `build.gradle.kts`.
   - Use `org.luckypray.dexkit.DexKitBridge` (query/matcher API) for runtime resolution of obfuscated classes, methods, and fields. Load the `dexkit` native library as needed and close the bridge after resolving.
3. **Direct hooks on obfuscated classes are forbidden.**
   - Do not hardcode obfuscated class/method names in hook code (`Class.forName("a.b.c")`, string-literal `hook(...)`, etc.).
   - Resolve obfuscated targets dynamically at runtime with DexKit from stable anchors, method/field signatures, call graphs, or structural matching, then hook the resolved handles. Keep version-specific symbol data under a `symbols/` package or JSON asset and fail gracefully when resolution is partial.
   - Hooking stable non-obfuscated framework/app APIs directly is fine.
4. **No binary dumps in the repository.**
   - Keep APK, DEX, SO, JAR, decompiled trees, and temporary scripts outside `apps/` (CI uses `/tmp/apk_analy`). Do not commit `.apk`, `.dex`, `.so`, `.jar`, keystores, or credentials.
5. **Resumable work.**
   - Update `apps/<slug>/analysis/progress.json` and source files incrementally. Do not rely only on conversation memory.
   - Do not run `git commit`, `git push`, `git reset`, or branch operations during analysis; CI checkpoints the working tree automatically.
   - Create `apps/<slug>/analysis/DONE` only after the module builds and matches the request. CI verifies the build before marking the app complete.

## Validation

```sh
python3 scripts/validate_app.py apps/<slug>
./gradlew --no-daemon :apps:<slug>:assembleDebug :apps:<slug>:lintDebug
python3 -m unittest discover -s tests -v
```

`validate_app.py` enforces API 102, DexKit dependency/import, no binary dumps, and consistent module metadata.

Do not start an emulator or install APKs on a device unless explicitly requested. Keep user-facing strings and docs in the app directory updated when behavior changes.
