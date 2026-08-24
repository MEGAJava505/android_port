#!/usr/bin/env python3
"""Verify that the assembled application packages the MKXP Android runtime."""

from __future__ import annotations

import argparse
import re
import subprocess
import zipfile
from pathlib import Path


EXPECTED_ABIS = ("arm64-v8a", "x86_64")
EXPECTED_LIBRARIES = ("libmkxp_runtime.so", "libopenal.so")
EXPECTED_COMPONENTS = {
    "io.github.megajava505.androidport.runtimemkxp.MkxpRuntimeActivity": "activity",
    "io.github.megajava505.androidport.runtimemkxp.MkxpRuntimeService": "service",
}
EXPECTED_PROCESS = ":mkxp_runtime"


def run(*args: str) -> str:
    return subprocess.check_output(args, text=True, stderr=subprocess.STDOUT)


def manifest_components(xmltree: str) -> dict[str, tuple[str, dict[str, str]]]:
    components: dict[str, tuple[str, dict[str, str]]] = {}
    current_kind: str | None = None
    current_indent = -1
    attributes: dict[str, str] = {}

    def finish() -> None:
        nonlocal current_kind, attributes
        name = attributes.get("name")
        if current_kind is not None and name is not None:
            components[name] = (current_kind, attributes.copy())
        current_kind = None
        attributes = {}

    for line in xmltree.splitlines():
        element = re.match(r"^(\s*)E: (activity|service)\s", line)
        if element:
            finish()
            current_indent = len(element.group(1))
            current_kind = element.group(2)
            continue
        if current_kind is None:
            continue
        indent = len(line) - len(line.lstrip())
        if indent <= current_indent and line.lstrip().startswith("E: "):
            finish()
            continue
        if indent != current_indent + 2:
            continue
        raw_attribute = re.search(r"android:(name|process).*?Raw: \"([^\"]*)\"", line)
        if raw_attribute:
            attributes[raw_attribute.group(1)] = raw_attribute.group(2)
        bool_attribute = re.search(r"android:exported.*?=(true|false)\s*$", line)
        if bool_attribute:
            attributes["exported"] = bool_attribute.group(1)
    finish()
    return components


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path, default=Path("app/build/outputs/apk/debug/app-debug.apk"))
    parser.add_argument("--aapt2", type=Path, required=True)
    parser.add_argument("--zipalign", type=Path, required=True)
    args = parser.parse_args()

    errors: list[str] = []
    if not args.apk.is_file():
        errors.append(f"APK missing: {args.apk}")
    if not args.aapt2.is_file():
        errors.append(f"aapt2 missing: {args.aapt2}")
    if not args.zipalign.is_file():
        errors.append(f"zipalign missing: {args.zipalign}")
    if errors:
        print("MKXP APK verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1

    with zipfile.ZipFile(args.apk) as apk:
        entries = {entry.filename: entry for entry in apk.infolist()}
        for abi in EXPECTED_ABIS:
            for library in EXPECTED_LIBRARIES:
                name = f"lib/{abi}/{library}"
                entry = entries.get(name)
                if entry is None:
                    errors.append(f"missing packaged library: {name}")
                elif entry.file_size <= 0:
                    errors.append(f"empty packaged library: {name}")
                elif entry.compress_type != zipfile.ZIP_DEFLATED:
                    errors.append(f"native library must use legacy extraction packaging: {name}")
        native_names = set(EXPECTED_LIBRARIES)
        for name in entries:
            parts = name.split("/")
            if len(parts) == 3 and parts[0] == "lib" and parts[2] in native_names and parts[1] not in EXPECTED_ABIS:
                errors.append(f"unexpected MKXP ABI packaged: {name}")

    try:
        xmltree = run(str(args.aapt2), "dump", "xmltree", str(args.apk), "--file", "AndroidManifest.xml")
        if not re.search(r"android:extractNativeLibs.*=true\s*$", xmltree, re.MULTILINE):
            errors.append("manifest must enable native extraction for the packaged Box64 executable")
        components = manifest_components(xmltree)
        for name, kind in EXPECTED_COMPONENTS.items():
            component = components.get(name)
            if component is None:
                errors.append(f"manifest component missing: {name}")
                continue
            actual_kind, attributes = component
            if actual_kind != kind:
                errors.append(f"manifest component has wrong kind: {name} ({actual_kind})")
            if attributes.get("exported") != "false":
                errors.append(f"manifest component must be non-exported: {name}")
            if attributes.get("process") != EXPECTED_PROCESS:
                errors.append(f"manifest component has wrong process: {name}")
    except subprocess.CalledProcessError as exc:
        errors.append(f"aapt2 manifest inspection failed: {exc.output.strip()}")

    try:
        run(str(args.zipalign), "-c", "-P", "16", "4", str(args.apk))
    except subprocess.CalledProcessError as exc:
        errors.append(f"APK 16 KiB zip alignment failed: {exc.output.strip()}")

    if errors:
        print("MKXP APK verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Verified MKXP service/activity, extracted arm64-v8a/x86_64 native packaging, and APK alignment")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
