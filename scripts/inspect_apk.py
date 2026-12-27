#!/usr/bin/env python3
"""Inspect a downloaded base APK with Android build-tools and emit metadata."""

from __future__ import annotations

import argparse
import glob
import json
import os
from pathlib import Path
import re
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common


def find_build_tool(name: str) -> str:
    override = os.environ.get(f"APK_ANALYZE_{name.upper()}")
    if override and Path(override).is_file():
        return override
    android_home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    candidates = sorted(glob.glob(os.path.join(android_home, "build-tools", "*", name)), reverse=True)
    for candidate in candidates:
        if Path(candidate).is_file():
            return candidate
    found = subprocess.run(["which", name], capture_output=True, text=True).stdout.strip()
    if found:
        return found
    raise FileNotFoundError(f"Could not locate Android build-tool: {name}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--expected-package", default="")
    args = parser.parse_args()

    apk = Path(args.apk)
    aapt2 = find_build_tool("aapt2")
    apksigner = find_build_tool("apksigner")

    badging = subprocess.run(
        [aapt2, "dump", "badging", str(apk)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    version_name_match = re.search(r"versionName='([^']*)'", badging)
    version_code_match = re.search(r"versionCode='([^']*)'", badging)
    package_match = re.search(r"package: name='([^']*)'", badging)
    label_match = re.search(r"application-label:'([^']*)'", badging)
    if not version_name_match or not version_code_match or not package_match:
        raise ValueError("Could not extract package/version from base APK badging")
    package = package_match.group(1)
    version_name = version_name_match.group(1)
    version_code = version_code_match.group(1)
    if args.expected_package and package != args.expected_package:
        raise ValueError(f"APK package '{package}' does not match requested '{args.expected_package}'")
    if not version_name.strip():
        raise ValueError(f"Unexpected empty versionName in APK: {version_name!r}")

    cert_output = subprocess.run(
        [apksigner, "verify", "--print-certs", str(apk)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    cert_match = re.search(r"Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", cert_output)
    cert_sha256 = cert_match.group(1).replace(":", "").lower() if cert_match else ""

    info = {
        "apk": str(apk),
        "package": package,
        "version_name": version_name,
        "version_code": version_code,
        "label": label_match.group(1) if label_match else "",
        "certificate_sha256": cert_sha256,
        "size_bytes": apk.stat().st_size,
    }
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(info, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    common.write_github_output(
        {
            "apk_package": package,
            "version_name": version_name,
            "version_code": version_code,
            "cert_sha256": cert_sha256,
        }
    )
    print(json.dumps(info, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
