#!/usr/bin/env bash
# Runs inside an active Android Emulator session (e.g. reactivecircus/android-emulator-runner)
# on x86_64 KVM with Google APIs arm64-v8a binary translation (libndk_translation).
#
# Verifies:
#   1. The booted emulator advertises arm64-v8a support in ro.product.cpu.abilist.
#   2. The arm64-only build of the unified LSPosed module (:app with -Parm64Only=true)
#      contains only arm64-v8a native libraries, installs cleanly, and is assigned
#      primaryCpuAbi=arm64-v8a by PackageManager.
#   3. Optional: installs and smoke-launches a real target arm64 Android app
#      (TARGET_APK + TARGET_SPLITS_DIR) and checks for fatal native ABI linker errors.
#   4. Runs ApkAnalyEmulatorTest via `am instrument` inside the arm64-v8a process,
#      testing native libdexkit.so + DexKitBridge dynamic symbol resolution on Android.
set -euo pipefail

ARM64_MODULE_APK="${ARM64_MODULE_APK:-app/build/outputs/apk/debug/app-debug.apk}"
ANDROID_TEST_APK="${ANDROID_TEST_APK:-app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}"
TARGET_APK="${TARGET_APK:-}"
TARGET_SPLITS_DIR="${TARGET_SPLITS_DIR:-}"
TARGET_PACKAGE="${TARGET_PACKAGE:-}"
TARGET_SLUG="${TARGET_SLUG:-}"

echo "=== Waiting for Android Emulator boot & PackageManager ==="
adb wait-for-device
for _ in $(seq 1 90); do
  booted="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [[ "$booted" == "1" ]] && adb shell pm path android >/dev/null 2>&1; then
    break
  fi
  sleep 2
done

abilist="$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
sdk_ver="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
echo "Emulator SDK=${sdk_ver}, ro.product.cpu.abilist=${abilist}"

if [[ ",${abilist}," != *",arm64-v8a,"* ]]; then
  echo "::error::Emulator system image does not support arm64-v8a (abilist=${abilist}). Use target: google_apis." >&2
  exit 1
fi

if [[ ! -f "$ARM64_MODULE_APK" ]]; then
  echo "::error::Missing arm64 module APK: $ARM64_MODULE_APK" >&2
  exit 1
fi
if [[ ! -f "$ANDROID_TEST_APK" ]]; then
  echo "::error::Missing androidTest APK: $ANDROID_TEST_APK" >&2
  exit 1
fi

echo "=== Verifying module test APK contains only arm64-v8a native libraries ==="
apk_libs="$(unzip -Z1 "$ARM64_MODULE_APK" 'lib/*' 2>/dev/null || true)"
echo "$apk_libs"
if ! grep -q '^lib/arm64-v8a/libdexkit\.so$' <<<"$apk_libs"; then
  echo "::error::Expected lib/arm64-v8a/libdexkit.so in $ARM64_MODULE_APK" >&2
  exit 1
fi
if grep -Eq '^lib/(x86|x86_64|armeabi-v7a)/' <<<"$apk_libs"; then
  echo "::error::Expected arm64-only APK for emulator test (build with -Parm64Only=true), found non-arm64 libs" >&2
  exit 1
fi

echo "=== Installing arm64-only module APK and androidTest APK ==="
adb install -r "$ARM64_MODULE_APK"
adb install -r "$ANDROID_TEST_APK"

primary_abi="$(adb shell dumpsys package dev.tqmane.apkanaly | grep -m1 'primaryCpuAbi=' | tr -d '\r' | xargs || true)"
echo "Installed dev.tqmane.apkanaly -> ${primary_abi}"
if [[ "$primary_abi" != *"primaryCpuAbi=arm64-v8a"* ]]; then
  echo "::error::Expected dev.tqmane.apkanaly to install with primaryCpuAbi=arm64-v8a, got '${primary_abi}'" >&2
  exit 1
fi

if [[ -n "$TARGET_APK" && -f "$TARGET_APK" ]]; then
  echo "=== Installing target arm64 app (${TARGET_PACKAGE:-unknown}) ==="
  install_apks=("$TARGET_APK")
  if [[ -n "$TARGET_SPLITS_DIR" && -d "$TARGET_SPLITS_DIR" ]]; then
    while IFS= read -r -d '' split_apk; do
      install_apks+=("$split_apk")
    done < <(find "$TARGET_SPLITS_DIR" -maxdepth 1 -type f -name '*.apk' -print0 | sort -z)
  fi

  if (( ${#install_apks[@]} > 1 )); then
    echo "Installing base + $(( ${#install_apks[@]} - 1 )) split APK(s)"
    adb install-multiple -r --abi arm64-v8a "${install_apks[@]}" \
      || adb install-multiple -r "${install_apks[@]}"
  else
    adb install -r --abi arm64-v8a "$TARGET_APK" \
      || adb install -r "$TARGET_APK"
  fi

  if [[ -n "$TARGET_PACKAGE" ]]; then
    target_abi="$(adb shell dumpsys package "$TARGET_PACKAGE" | grep -m1 'primaryCpuAbi=' | tr -d '\r' | xargs || true)"
    echo "Installed ${TARGET_PACKAGE} -> ${target_abi}"

    adb logcat -c || true
    launcher="$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$TARGET_PACKAGE" 2>/dev/null | tail -n 1 | tr -d '\r' || true)"
    if [[ -n "$launcher" && "$launcher" == *"/"* ]]; then
      echo "Smoke-launching ${launcher}"
      adb shell am start -W -n "$launcher" >/dev/null 2>&1 || true
      sleep 5
      fatal_abi="$(adb logcat -d -v brief *:E 2>/dev/null | grep -E "UnsatisfiedLinkError.*(arm64|aarch64|x86)|dlopen failed:.*${TARGET_PACKAGE}" || true)"
      if [[ -n "$fatal_abi" ]]; then
        echo "::error::Target arm64 app failed with native ABI linker error:" >&2
        echo "$fatal_abi" >&2
        exit 1
      fi
      adb shell am force-stop "$TARGET_PACKAGE" >/dev/null 2>&1 || true
    else
      echo "No main LAUNCHER activity resolved for ${TARGET_PACKAGE}; skipping UI launch"
    fi
  fi
fi

echo "=== Running ApkAnalyEmulatorTest in arm64-v8a process ==="
adb logcat -c || true
inst_args=(-w -r -e expectArm64Process true)
if [[ -n "$TARGET_PACKAGE" ]]; then
  inst_args+=(-e targetPackage "$TARGET_PACKAGE")
  device_apk_path="$(adb shell pm path "$TARGET_PACKAGE" 2>/dev/null | tr -d '\r' | sed 's/^package://' | grep -E '/base\.apk$' | head -n 1 || true)"
  if [[ -z "$device_apk_path" ]]; then
    device_apk_path="$(adb shell pm path "$TARGET_PACKAGE" 2>/dev/null | tr -d '\r' | sed 's/^package://' | head -n 1 || true)"
  fi
  if [[ -n "$device_apk_path" ]]; then
    echo "Resolved on-device APK for ${TARGET_PACKAGE}: ${device_apk_path}"
    inst_args+=(-e targetApkPath "$device_apk_path")
  fi
fi
if [[ -n "$TARGET_SLUG" ]]; then
  inst_args+=(-e targetSlug "$TARGET_SLUG")
fi

inst_out="$(mktemp)"
trap 'rm -f "$inst_out"' EXIT
set +e
adb shell am instrument "${inst_args[@]}" dev.tqmane.apkanaly.test/androidx.test.runner.AndroidJUnitRunner | tee "$inst_out"
inst_rc=${PIPESTATUS[0]}
set -e

if [[ $inst_rc -ne 0 ]] || grep -q 'FAILURES!!!' "$inst_out" || ! grep -q 'OK (' "$inst_out"; then
  echo "::error::Instrumented arm64 emulator tests failed" >&2
  echo "=== Recent error logcat ===" >&2
  adb logcat -d -v time *:E | tail -n 120 >&2 || true
  exit 1
fi

echo "=== ARM64 Android Emulator test suite passed ==="
