#!/usr/bin/env python3
"""Verify the locally built ARM64 Wine Surface/Vulkan diagnostic bridge."""

from __future__ import annotations

import argparse
import re
import subprocess
from pathlib import Path


EXPECTED_NDK = "28.2.13676358"
EXPECTED_JNI = {
    "Java_io_github_megajava505_androidport_runtimewine_WineDisplayProbeBridge_nativeProbe",
    "Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativeCreate",
    "Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativeGetHardwareBuffer",
    "Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativePresent",
    "Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativeClose",
}
ALLOWED_NEEDED = {
    "libandroid.so",
    "libc.so",
    "libdl.so",
    "libEGL.so",
    "libGLESv2.so",
    "libm.so",
}


def run(*args: str | Path) -> str:
    return subprocess.check_output(
        [str(item) for item in args],
        text=True,
        stderr=subprocess.STDOUT,
    )


def validate_elf(
    header: str,
    program: str,
    dynamic: str,
    symbols: str,
    sections: str,
) -> list[str]:
    errors: list[str] = []
    if "Class:                             ELF64" not in header:
        errors.append("probe is not ELF64")
    if "Machine:                           AArch64" not in header:
        errors.append("probe is not AArch64")
    if not re.search(r"^\s*Type:\s+DYN\b", header, re.MULTILINE):
        errors.append("probe is not an ELF shared object")
    aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
    if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
        errors.append(f"LOAD alignment below 16 KiB: {aligns}")
    stack = next((line for line in program.splitlines() if line.lstrip().startswith("GNU_STACK")), "")
    if not stack or re.search(r"\bRWE\b", stack):
        errors.append("probe stack is executable or missing")
    needed = set(re.findall(r"Shared library: \[([^]]+)]", dynamic))
    unexpected = sorted(needed - ALLOWED_NEEDED)
    if unexpected:
        errors.append(f"unexpected shared dependencies: {unexpected}")
    if "Library soname: [libwine_display_probe.so]" not in dynamic:
        errors.append("probe SONAME mismatch")
    if "libvulkan.so" in needed:
        errors.append("probe must dynamically gate the optional Vulkan loader")
    java_exports = set(re.findall(r"\b(Java_[A-Za-z0-9_]+)\s*$", symbols, re.MULTILINE))
    if java_exports != EXPECTED_JNI:
        errors.append(f"unexpected JNI exports: {sorted(java_exports)}")
    if re.search(r"\s\.debug_[A-Za-z0-9_.-]+\s", sections):
        errors.append("packaged probe still contains debug sections")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--artifact", type=Path, required=True)
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    args = parser.parse_args()
    errors: list[str] = []
    if not args.artifact.is_file():
        errors.append(f"probe artifact is missing: {args.artifact}")
    else:
        errors.extend(
            validate_elf(
                run(args.readelf, "-hW", args.artifact),
                run(args.readelf, "-lW", args.artifact),
                run(args.readelf, "-dW", args.artifact),
                run(args.readelf, "-sW", args.artifact),
                run(args.readelf, "-SW", args.artifact),
            ),
        )
    properties = args.ndk / "source.properties"
    if not properties.is_file() or (
        f"Pkg.Revision = {EXPECTED_NDK}" not in properties.read_text(encoding="utf-8")
    ):
        errors.append("NDK revision mismatch")
    if errors:
        print("Wine display probe verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Verified Wine display probe ARM64 ELF, dependencies, JNI export, stripping, and 16 KiB alignment")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
