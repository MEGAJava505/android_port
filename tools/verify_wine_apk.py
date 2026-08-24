#!/usr/bin/env python3
"""Verify dormant Wine service and source-built Box64 packaging in the APK."""

from __future__ import annotations

import argparse
import hashlib
import re
import subprocess
import zipfile
from pathlib import Path

BOX64_ENTRY = "lib/arm64-v8a/libbox64.so"
LICENSE_ENTRY = "assets/runtime-wine/licenses/Box64-LICENSE.txt"
SERVICE = "io.github.megajava505.androidport.runtimewine.WineRuntimeService"


def run(*args: str | Path) -> str:
    return subprocess.check_output([str(item) for item in args], text=True, stderr=subprocess.STDOUT)


def digest(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def normalized_license(value: bytes) -> str:
    return value.decode("utf-8").replace("\r\n", "\n").strip()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path, default=Path("app/build/outputs/apk/debug/app-debug.apk"))
    parser.add_argument("--staged-box64", type=Path, default=Path("third_party/staged/box64/android/arm64-v8a/box64"))
    parser.add_argument("--source-license", type=Path, default=Path("third_party/src/box64/LICENSE"))
    parser.add_argument("--aapt2", type=Path, required=True)
    parser.add_argument("--zipalign", type=Path, required=True)
    args = parser.parse_args()

    errors: list[str] = []
    for required in (args.apk, args.staged_box64, args.source_license, args.aapt2, args.zipalign):
        if not required.is_file():
            errors.append(f"required file missing: {required}")
    if errors:
        return report(errors)

    with zipfile.ZipFile(args.apk) as apk:
        entries = {entry.filename: entry for entry in apk.infolist()}
        box64 = entries.get(BOX64_ENTRY)
        if box64 is None:
            errors.append(f"missing packaged Box64: {BOX64_ENTRY}")
        else:
            packaged = apk.read(box64)
            if digest(packaged) != digest(args.staged_box64.read_bytes()):
                errors.append("packaged Box64 digest differs from verified staging")
            if box64.compress_type != zipfile.ZIP_DEFLATED:
                errors.append("Box64 must be compressed so PackageManager extracts an executable file")
        unexpected = sorted(
            name for name in entries
            if name.startswith("lib/") and name.endswith("/libbox64.so") and name != BOX64_ENTRY
        )
        if unexpected:
            errors.append(f"unexpected Box64 ABIs packaged: {unexpected}")
        license_entry = entries.get(LICENSE_ENTRY)
        if license_entry is None:
            errors.append(f"missing packaged Box64 license: {LICENSE_ENTRY}")
        elif normalized_license(apk.read(license_entry)) != normalized_license(args.source_license.read_bytes()):
            errors.append("packaged Box64 license differs from pinned source")

    try:
        xmltree = run(args.aapt2, "dump", "xmltree", args.apk, "--file", "AndroidManifest.xml")
        if not re.search(r"android:extractNativeLibs.*=true\s*$", xmltree, re.MULTILINE):
            errors.append("manifest does not request native library extraction")
        service_block = re.search(
            rf"E: service .*?android:name.*?Raw: \"{re.escape(SERVICE)}\"(?P<body>.*?)(?=\n\s*E: (?:service|activity|provider)|\Z)",
            xmltree,
            re.DOTALL,
        )
        if service_block is None:
            errors.append("Wine Binder service is absent from the manifest")
        else:
            body = service_block.group("body")
            if not re.search(r"android:exported.*=false\s*$", body, re.MULTILINE):
                errors.append("Wine Binder service must be non-exported")
            if 'android:process' not in body or 'Raw: ":wine_runtime"' not in body:
                errors.append("Wine Binder service must use the separate :wine_runtime process")
    except subprocess.CalledProcessError as error:
        errors.append(f"aapt2 manifest inspection failed: {error.output.strip()}")

    try:
        run(args.zipalign, "-c", "-P", "16", "4", args.apk)
    except subprocess.CalledProcessError as error:
        errors.append(f"APK alignment check failed: {error.output.strip()}")
    if errors:
        return report(errors)
    print("Verified exact Box64 APK bytes/license, ARM64-only packaging, native extraction, Binder process, and APK alignment")
    return 0


def report(errors: list[str]) -> int:
    print("Wine APK verification failed:")
    for error in errors:
        print(f"- {error}")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
