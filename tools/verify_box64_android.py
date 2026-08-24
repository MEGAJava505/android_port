#!/usr/bin/env python3
"""Verify the staged source-built Box64 Android executable."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import tomllib
from pathlib import Path

EXPECTED_ABI = "arm64-v8a"
EXPECTED_NDK = "28.2.13676358"
EXPECTED_API = 29
ALLOWED_NEEDED = {"libc.so", "libdl.so", "libm.so"}


def run(*args: str | Path) -> str:
    return subprocess.check_output([str(item) for item in args], text=True, stderr=subprocess.STDOUT)


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--stage", type=Path, default=Path("third_party/staged/box64/android/arm64-v8a"))
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    args = parser.parse_args()

    components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
    component = next(item for item in components if item["name"] == "Box64")
    binary = args.stage / "box64"
    license_file = args.stage / "LICENSE"
    metadata_file = args.stage / "build-manifest.json"
    errors: list[str] = []
    if not binary.is_file() or not license_file.is_file() or not metadata_file.is_file():
        errors.append("staged executable, license, or build manifest is missing")
    else:
        metadata = json.loads(metadata_file.read_text(encoding="utf-8"))
        expected_metadata = {
            "component": "Box64",
            "revision": component["revision"],
            "abi": EXPECTED_ABI,
            "androidApi": EXPECTED_API,
            "ndkRevision": EXPECTED_NDK,
            "box32": False,
            "stripped": True,
            "artifact": "box64",
            "license": "LICENSE",
        }
        for key, expected in expected_metadata.items():
            if metadata.get(key) != expected:
                errors.append(f"metadata {key} mismatch")
        if metadata.get("artifactSha256") != digest(binary):
            errors.append("artifact digest mismatch")
        if metadata.get("licenseSha256") != digest(license_file):
            errors.append("license digest mismatch")

        header = run(args.readelf, "-hW", binary)
        program = run(args.readelf, "-lW", binary)
        dynamic = run(args.readelf, "-dW", binary)
        sections = run(args.readelf, "-SW", binary)
        if "Class:                             ELF64" not in header:
            errors.append("artifact is not ELF64")
        if "Machine:                           AArch64" not in header:
            errors.append("artifact is not AArch64")
        if not re.search(r"^\s*Type:\s+DYN\b", header, re.MULTILINE) or not re.search(
            r"FLAGS_1.*\bPIE\b", dynamic,
        ):
            errors.append("artifact is not a PIE executable")
        if re.search(r"\s\.debug_[A-Za-z0-9_.-]+\s", sections):
            errors.append("debug sections were not stripped")
        aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
        if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
            errors.append(f"LOAD alignment below 16 KiB: {aligns}")
        needed = set(re.findall(r"Shared library: \[([^]]+)]", dynamic))
        unexpected = sorted(needed - ALLOWED_NEEDED)
        if unexpected:
            errors.append(f"unexpected shared dependencies: {unexpected}")

    ndk_properties = args.ndk / "source.properties"
    if not ndk_properties.is_file() or f"Pkg.Revision = {EXPECTED_NDK}" not in ndk_properties.read_text(encoding="utf-8"):
        errors.append("NDK revision mismatch")
    if component.get("ndk_revision") != EXPECTED_NDK:
        errors.append("component manifest NDK revision mismatch")
    if errors:
        print("Box64 Android verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Verified Box64 source pin, license, digest, Android AArch64 PIE, dependencies, and 16 KiB alignment")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
