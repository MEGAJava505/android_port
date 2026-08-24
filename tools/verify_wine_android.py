#!/usr/bin/env python3
"""Verify the normalized source-built Wine/Box64 Android bundle."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import struct
import subprocess
import tomllib
from pathlib import Path

BUNDLE_ID = "wine-box64-arm64-baseline-1"
BUNDLE_MAGIC = "android-port-wine-bundle-v1"
EXPECTED_NDK = "28.2.13676358"
EXPECTED_API = 29
EXPECTED_LLVM_MINGW = "20260616"
EXPECTED_LLVM = "22.1.8"
EXPECTED_LLVM_MINGW_SHA256 = "534b92e067b22a6b4441f48ae9240a3341b17825d04d577eab0cf85c44b4deda"
EXPECTED_WINLATOR = "6b829aaea5ba5b264364c7cc060c3a7b2ac83771"
EXPECTED_WINE_LICENSE_SHA256 = "e237fa56668030e928551ddd60f05df5fe957f75eab874bbd017e085ed722e7c"
REQUIRED_EXECUTABLES = {"bin/box64", "wine/bin/wine64", "wine/bin/wineserver"}
EXECUTABLE_PATHS = REQUIRED_EXECUTABLES | {
    "wine/lib/wine/x86_64-unix/wine",
    "wine/lib/wine/x86_64-unix/wine-preloader",
}
REQUIRED_PE = {
    "wine/lib/wine/x86_64-windows/ntdll.dll",
    "wine/lib/wine/x86_64-windows/kernel32.dll",
    "wine/lib/wine/x86_64-windows/cmd.exe",
    "wine/lib/wine/x86_64-windows/wineboot.exe",
}
ALLOWED_NEEDED = {"libc.so", "libdl.so", "libm.so", "ntdll.so", "win32u.so"}
SAFE_PATH = re.compile(r"^[A-Za-z0-9._+/-]+$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")


def output(*args: str | Path) -> str:
    return subprocess.check_output([str(item) for item in args], text=True, stderr=subprocess.STDOUT)


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def component(manifest: Path, name: str) -> dict[str, object]:
    items = tomllib.loads(manifest.read_text(encoding="utf-8"))["component"]
    return next(item for item in items if item["name"] == name)


def parse_inventory(path: Path) -> tuple[dict[str, str], dict[str, tuple[str, str]]]:
    lines = path.read_text(encoding="utf-8").splitlines()
    if not lines or lines[0] != BUNDLE_MAGIC:
        raise ValueError("invalid inventory magic")
    properties: dict[str, str] = {}
    files: dict[str, tuple[str, str]] = {}
    for line in lines[1:]:
        if line.startswith("file="):
            fields = line.removeprefix("file=").split("\t")
            if len(fields) != 3 or not SHA256.fullmatch(fields[0]) or fields[1] not in {"r", "x"}:
                raise ValueError("invalid inventory file entry")
            relative = fields[2]
            if (
                len(relative) not in range(1, 241)
                or not SAFE_PATH.fullmatch(relative)
                or any(part in {"", ".", ".."} for part in relative.split("/"))
                or relative in files
            ):
                raise ValueError(f"unsafe or duplicate inventory path: {relative}")
            files[relative] = (fields[0], fields[1])
        elif line:
            key, separator, value = line.partition("=")
            if not separator or not key or not value or key in properties:
                raise ValueError("invalid inventory property")
            properties[key] = value
    return properties, files


def pe_machine(path: Path) -> int | None:
    with path.open("rb") as stream:
        header = stream.read(64)
        if len(header) < 64 or header[:2] != b"MZ":
            return None
        offset = struct.unpack_from("<I", header, 0x3C)[0]
        stream.seek(offset)
        pe = stream.read(26)
    if len(pe) < 26 or pe[:4] != b"PE\0\0":
        return None
    machine = struct.unpack_from("<H", pe, 4)[0]
    optional_magic = struct.unpack_from("<H", pe, 24)[0]
    return machine if optional_magic == 0x20B else -machine


def verify_elf(path: Path, relative: str, readelf: Path, errors: list[str]) -> set[str]:
    header = output(readelf, "-hW", path)
    program = output(readelf, "-lW", path)
    sections = output(readelf, "-SW", path)
    dynamic_output = output(readelf, "-dW", path)
    dynamic = "" if "There is no dynamic section" in dynamic_output else dynamic_output
    expected_machine = "AArch64" if relative == "bin/box64" else "Advanced Micro Devices X86-64"
    if "Class:                             ELF64" not in header or expected_machine not in header:
        errors.append(f"ELF ABI mismatch: {relative}")
    if re.search(r"\s\.debug_[A-Za-z0-9_.-]+\s", sections) or re.search(r"\s\.symtab\s", sections):
        errors.append(f"ELF debug/symbol sections were not stripped: {relative}")
    aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
    if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
        errors.append(f"ELF LOAD alignment below 16 KiB: {relative}")
    if relative in REQUIRED_EXECUTABLES:
        if "/system/bin/linker64" not in program:
            errors.append(f"Android interpreter mismatch: {relative}")
        if not re.search(r"^\s*Type:\s+DYN\b", header, re.MULTILINE) or "PIE" not in dynamic:
            errors.append(f"required executable is not PIE: {relative}")
    return set(re.findall(r"Shared library: \[([^]]+)]", dynamic))


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument(
        "--stage", type=Path, default=Path("third_party/staged/wine-box64/android/arm64-v8a"),
    )
    parser.add_argument(
        "--box64-stage", type=Path, default=Path("third_party/staged/box64/android/arm64-v8a"),
    )
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    args = parser.parse_args()
    errors: list[str] = []
    wine = component(args.manifest, "Wine")
    box64 = component(args.manifest, "Box64")
    inventory_path = args.stage / "bundle.inventory"
    metadata_path = args.stage / "build-manifest.json"
    if not inventory_path.is_file() or not metadata_path.is_file():
        print("Wine Android verification failed:\n- bundle inventory or build manifest is missing")
        return 1
    try:
        properties, declared = parse_inventory(inventory_path)
    except ValueError as error:
        print(f"Wine Android verification failed:\n- {error}")
        return 1
    expected_properties = {
        "bundleId": BUNDLE_ID,
        "hostAbi": "arm64-v8a",
        "guestArchitectures": "x86_64",
        "wineRevision": str(wine["revision"]),
        "box64Revision": str(box64["revision"]),
        "winlatorReferenceRevision": EXPECTED_WINLATOR,
    }
    if properties != expected_properties:
        errors.append("inventory identity or source pins mismatch")

    actual: dict[str, Path] = {}
    for path in args.stage.rglob("*"):
        relative = path.relative_to(args.stage).as_posix()
        if path.is_symlink():
            errors.append(f"symlink rejected: {relative}")
        elif path.is_file() and relative != "bundle.inventory":
            actual[relative] = path
    if set(actual) != set(declared):
        missing = sorted(set(declared) - set(actual))
        extra = sorted(set(actual) - set(declared))
        errors.append(f"inventory tree mismatch: missing={missing[:1]} extra={extra[:1]}")
    total = 0
    for relative, path in actual.items():
        total += path.stat().st_size
        expected_hash, mode = declared.get(relative, ("", ""))
        if digest(path) != expected_hash:
            errors.append(f"digest mismatch: {relative}")
    if len(actual) > 2048 or total > 4 * 1024 * 1024 * 1024:
        errors.append("bundle exceeds runtime verifier bounds")
    declared_executables = {relative for relative, (_, mode) in declared.items() if mode == "x"}
    if declared_executables != EXECUTABLE_PATHS:
        errors.append(
            "inventory executable set mismatch: "
            f"missing={sorted(EXECUTABLE_PATHS - declared_executables)} "
            f"extra={sorted(declared_executables - EXECUTABLE_PATHS)}",
        )
    for relative in REQUIRED_PE:
        if relative not in actual:
            errors.append(f"required PE runtime file missing: {relative}")

    metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
    expected_metadata = {
        "bundleId": BUNDLE_ID,
        "androidApi": EXPECTED_API,
        "ndkRevision": EXPECTED_NDK,
        "wineRevision": wine["revision"],
        "box64Revision": box64["revision"],
        "llvmMingwVersion": EXPECTED_LLVM_MINGW,
        "llvmVersion": EXPECTED_LLVM,
        "llvmMingwArchiveSha256": EXPECTED_LLVM_MINGW_SHA256,
        "profile": "headless-bionic-x86_64",
        "sourcePatched": False,
    }
    for key, expected in expected_metadata.items():
        if metadata.get(key) != expected:
            errors.append(f"build metadata mismatch: {key}")

    needed: set[str] = set()
    pe_count = 0
    elf_count = 0
    for relative, path in actual.items():
        with path.open("rb") as stream:
            magic = stream.read(4)
        if magic == b"\x7fELF":
            elf_count += 1
            needed.update(verify_elf(path, relative, args.readelf, errors))
        if relative.startswith("wine/lib/wine/x86_64-windows/"):
            pe_count += 1
            if pe_machine(path) != 0x8664:
                errors.append(f"PE32+ x86_64 mismatch: {relative}")
    unexpected_needed = sorted(needed - ALLOWED_NEEDED)
    if unexpected_needed:
        errors.append(f"unexpected ELF dependencies: {unexpected_needed}")
    if pe_count < 500 or elf_count < 25:
        errors.append(f"runtime closure unexpectedly small: PE={pe_count} ELF={elf_count}")
    wine_license = args.stage / "licenses/Wine-COPYING.LIB"
    box_license = args.stage / "licenses/Box64-LICENSE"
    if not wine_license.is_file() or not box_license.is_file():
        errors.append("runtime license files are missing")
    else:
        if digest(wine_license) != EXPECTED_WINE_LICENSE_SHA256:
            errors.append("Wine license digest mismatch")
        if digest(box_license) != digest(args.box64_stage / "LICENSE"):
            errors.append("Box64 license digest mismatch")
    ndk_properties = args.ndk / "source.properties"
    if not ndk_properties.is_file() or f"Pkg.Revision = {EXPECTED_NDK}" not in ndk_properties.read_text(encoding="utf-8"):
        errors.append("NDK revision mismatch")
    if errors:
        print("Wine Android verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(
        f"Verified Wine/Box64 bundle: {len(actual)} files, {total} bytes, "
        f"{pe_count} PE32+ x86_64 files, {elf_count} aligned Android ELFs",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
