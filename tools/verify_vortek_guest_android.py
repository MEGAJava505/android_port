#!/usr/bin/env python3
"""Verify the staged Vortek x86_64/Bionic guest Vulkan ICD."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import tomllib
from pathlib import Path


EXPECTED_NDK = "28.2.13676358"
EXPECTED_API = 29
EXPECTED_ABI = "x86_64"
EXPECTED_SOURCE_REVISION = "ab7329c4b445a4abd9b9af91b8148e1ca41464fa"
EXPECTED_HEADERS_REVISION = "36872f9062b17b1a30b8ed1d81ca5ea6bb608a72"
EXPECTED_HEADER_VERSION = 302
EXPECTED_ARTIFACT = "lib/libvulkan_vortek.so"
EXPECTED_FIXTURE = "bin/vortek_context_fixture"
EXPECTED_ICD_PATH = "share/vulkan/icd.d/android-port-vortek-x86_64.json"
EXPECTED_ICD = {
    "ICD": {
        "api_version": "1.1.128",
        "library_path": "../../../lib/libvulkan_vortek.so",
    },
    "file_format_version": "1.0.0",
}
EXPECTED_FILES = {
    "MODIFICATIONS.md",
    "build-manifest.json",
    EXPECTED_FIXTURE,
    EXPECTED_ARTIFACT,
    "licenses/Vortek-LICENSE",
    "licenses/Vulkan-Headers-LICENSE.md",
    EXPECTED_ICD_PATH,
}
EXPECTED_PATCHED_FILES = {
    "CMakeLists.txt": "a9e14c622fa63b462978ad012b32bde228fa8f1a9fc72ef6b21b284ff3a26e05",
    "android-port-context-fixture.c":
        "10ea534edff7542d1c35066fad1c255fca412baff783d3003e826a963a464a44",
    "include/X11/Xlib.h": "131cc2bba2f0e9cce069eb67816f70e4b3595c3fd13a8c9344f1405ddc877a1e",
    "include/socket_utils.h": "88ea30dbb625564096667726efeeeba5f11fd509e105b1f4104c36ffc09fe3f2",
    "include/vortek.h": "41b2185142cdfc7ac7445dc68b762eac728fccfd0d1b51f8c1f5176374260efc",
    "src/main.c": "af2eda4aedd530b5c30bd9ca824d7fdb31a36ef6abd78727955e57c2350c9a0e",
    "src/ring_buffer.c": "df9bb4b822cca7e083d76dfb9987a38ed98e4e6a9b401155ede822dc0fb0ed02",
    "src/vulkan_calls.c": "e08f0be36a99f7569f15b8bd46256d18893dfb2ffb48b2f98d98cd165804da25",
}
EXPECTED_EXPORTS = {
    "vk_icdGetInstanceProcAddr",
    "vk_icdNegotiateLoaderICDInterfaceVersion",
}
EXPECTED_NEEDED = {"libc.so", "libdl.so", "liblog.so", "libm.so"}


def run(*args: str | Path) -> str:
    return subprocess.check_output(
        [str(item) for item in args],
        text=True,
        stderr=subprocess.STDOUT,
    )


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def validate_metadata(
    metadata: dict[str, object],
    artifact_sha256: str,
    fixture_sha256: str,
) -> list[str]:
    expected = {
        "abi": EXPECTED_ABI,
        "androidApi": EXPECTED_API,
        "artifact": EXPECTED_ARTIFACT,
        "artifactSha256": artifact_sha256,
        "component": "Vortek guest ICD",
        "contextFixture": EXPECTED_FIXTURE,
        "contextFixtureSha256": fixture_sha256,
        "diagnosticFixtureOnly": True,
        "icd": EXPECTED_ICD_PATH,
        "ndkRevision": EXPECTED_NDK,
        "patchedFiles": EXPECTED_PATCHED_FILES,
        "sourceRevision": EXPECTED_SOURCE_REVISION,
        "stripped": True,
        "vulkanHeaderVersion": EXPECTED_HEADER_VERSION,
        "vulkanHeadersRevision": EXPECTED_HEADERS_REVISION,
    }
    errors = [
        f"metadata {key} mismatch"
        for key, expected_value in expected.items()
        if metadata.get(key) != expected_value
    ]
    archive = metadata.get("sourceArchiveSha256")
    if not isinstance(archive, str) or not re.fullmatch(r"[0-9a-f]{64}", archive):
        errors.append("metadata sourceArchiveSha256 is invalid")
    if set(metadata) != set(expected) | {"sourceArchiveSha256"}:
        errors.append("metadata field inventory mismatch")
    return errors


def validate_elf(
    header: str,
    program: str,
    dynamic: str,
    symbols: str,
    sections: str,
) -> list[str]:
    errors: list[str] = []
    if "Class:                             ELF64" not in header:
        errors.append("guest ICD is not ELF64")
    if "Machine:                           Advanced Micro Devices X86-64" not in header:
        errors.append("guest ICD is not x86-64")
    if not re.search(r"^\s*Type:\s+DYN\b", header, re.MULTILINE):
        errors.append("guest ICD is not an ELF shared object")
    aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
    if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
        errors.append(f"LOAD alignment below 16 KiB: {aligns}")
    stack = next(
        (line for line in program.splitlines() if line.lstrip().startswith("GNU_STACK")),
        "",
    )
    if not stack or re.search(r"\bRWE\b", stack):
        errors.append("guest ICD stack is executable or missing")
    needed = set(re.findall(r"Shared library: \[([^]]+)]", dynamic))
    if needed != EXPECTED_NEEDED:
        errors.append(f"shared dependency set mismatch: {sorted(needed)}")
    if "Library soname: [libvulkan_vortek.so]" not in dynamic:
        errors.append("guest ICD SONAME mismatch")
    if "libvulkan.so" in needed or "libX11.so" in needed:
        errors.append("guest ICD must not link a host Vulkan loader or Xlib")
    defined = set()
    for line in symbols.splitlines():
        match = re.match(
            r"^\s*\d+:\s+\S+\s+\d+\s+\S+\s+\S+\s+\S+\s+(\S+)\s+(\S+)",
            line,
        )
        if match and match.group(1) != "UND":
            defined.add(match.group(2).split("@", 1)[0])
    missing = sorted(EXPECTED_EXPORTS - defined)
    if missing:
        errors.append(f"required ICD exports are absent: {missing}")
    java_exports = sorted(name for name in defined if name.startswith("Java_"))
    if java_exports:
        errors.append(f"guest ICD unexpectedly exports JNI entry points: {java_exports}")
    if re.search(r"\s\.debug_[A-Za-z0-9_.-]+\s", sections) or re.search(
        r"\s\.symtab\s",
        sections,
    ):
        errors.append("guest ICD still contains debug or static symbol sections")
    return errors


def validate_fixture_elf(
    header: str,
    program: str,
    dynamic: str,
    symbols: str,
    sections: str,
    content: bytes,
) -> list[str]:
    errors: list[str] = []
    if "Class:                             ELF64" not in header:
        errors.append("context fixture is not ELF64")
    if "Machine:                           Advanced Micro Devices X86-64" not in header:
        errors.append("context fixture is not x86-64")
    if not re.search(r"^\s*Type:\s+DYN\b", header, re.MULTILINE):
        errors.append("context fixture is not PIE")
    if "[Requesting program interpreter: /system/bin/linker64]" not in program:
        errors.append("context fixture Android interpreter mismatch")
    aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
    if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
        errors.append(f"context fixture LOAD alignment below 16 KiB: {aligns}")
    stack = next(
        (line for line in program.splitlines() if line.lstrip().startswith("GNU_STACK")),
        "",
    )
    if not stack or re.search(r"\bRWE\b", stack):
        errors.append("context fixture stack is executable or missing")
    needed = set(re.findall(r"Shared library: \[([^]]+)]", dynamic))
    expected_needed = {"libc.so", "libdl.so", "libm.so"}
    if needed != expected_needed:
        errors.append(f"context fixture dependency set mismatch: {sorted(needed)}")
    if "FLAGS_1" not in dynamic or "PIE" not in dynamic:
        errors.append("context fixture PIE dynamic flag is missing")
    if "libvulkan.so" in dynamic or "libX11.so" in dynamic:
        errors.append("context fixture must load the exact ICD directly")
    if "Java_" in symbols:
        errors.append("context fixture unexpectedly exports JNI symbols")
    if re.search(r"\s\.debug_[A-Za-z0-9_.-]+\s", sections) or re.search(
        r"\s\.symtab\s",
        sections,
    ):
        errors.append("context fixture still contains debug or static symbol sections")
    required_markers = (
        b"ANDROID_PORT_VORTEK_CONTEXT_OK",
        b"ANDROID_PORT_VORTEK_FRAME_OK",
        b"vk_icdGetInstanceProcAddr",
        b"vkCreateInstance",
        b"vkQueuePresentKHR",
        b"completion-barrier-failed",
    )
    missing = [marker.decode("ascii") for marker in required_markers if marker not in content]
    if missing:
        errors.append(f"context fixture markers missing: {missing}")
    if not 4_096 <= len(content) <= 128 * 1024:
        errors.append("context fixture size is outside the diagnostic bound")
    return errors


def source_archive_digest(repository: Path, revision: str) -> str:
    archive = subprocess.check_output(
        ["git", "-C", str(repository), "archive", "--format=tar", revision],
        stderr=subprocess.STDOUT,
    )
    return hashlib.sha256(archive).hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source-root", type=Path, default=Path("third_party/src"))
    parser.add_argument(
        "--stage",
        type=Path,
        default=Path("third_party/staged/wine-profile/vortek-guest/x86_64"),
    )
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    args = parser.parse_args()
    errors: list[str] = []

    actual_files = {
        path.relative_to(args.stage).as_posix()
        for path in args.stage.rglob("*")
        if path.is_file()
    } if args.stage.is_dir() else set()
    if actual_files != EXPECTED_FILES:
        errors.append(f"staged file inventory mismatch: {sorted(actual_files)}")
    if args.stage.is_dir() and any(path.is_symlink() for path in args.stage.rglob("*")):
        errors.append("staged tree contains symbolic links")

    artifact = args.stage / EXPECTED_ARTIFACT
    fixture = args.stage / EXPECTED_FIXTURE
    metadata_path = args.stage / "build-manifest.json"
    icd_path = args.stage / EXPECTED_ICD_PATH
    if artifact.is_file() and fixture.is_file() and metadata_path.is_file():
        try:
            metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
            errors.extend(validate_metadata(metadata, digest(artifact), digest(fixture)))
            expected_archive = source_archive_digest(
                args.source_root / "vortek-reference",
                EXPECTED_SOURCE_REVISION,
            )
            if metadata.get("sourceArchiveSha256") != expected_archive:
                errors.append("source archive digest mismatch")
        except (json.JSONDecodeError, OSError, subprocess.CalledProcessError) as exc:
            errors.append(f"build manifest cannot be verified: {exc}")
        errors.extend(
            validate_elf(
                run(args.readelf, "-hW", artifact),
                run(args.readelf, "-lW", artifact),
                run(args.readelf, "-dW", artifact),
                run(args.readelf, "--dyn-syms", "-W", artifact),
                run(args.readelf, "-SW", artifact),
            ),
        )
        errors.extend(
            validate_fixture_elf(
                run(args.readelf, "-hW", fixture),
                run(args.readelf, "-lW", fixture),
                run(args.readelf, "-dW", fixture),
                run(args.readelf, "--dyn-syms", "-W", fixture),
                run(args.readelf, "-SW", fixture),
                fixture.read_bytes(),
            ),
        )
    else:
        errors.append("guest ICD, context fixture or build manifest is missing")

    try:
        icd = json.loads(icd_path.read_text(encoding="utf-8"))
        if icd != EXPECTED_ICD:
            errors.append("ICD JSON contract mismatch")
    except (json.JSONDecodeError, OSError) as exc:
        errors.append(f"ICD JSON cannot be verified: {exc}")

    license_pairs = (
        (args.source_root / "vortek-reference/LICENSE", args.stage / "licenses/Vortek-LICENSE"),
        (
            args.source_root / "Vulkan-Headers-1.3.302/LICENSE.md",
            args.stage / "licenses/Vulkan-Headers-LICENSE.md",
        ),
    )
    for source, staged in license_pairs:
        if not source.is_file() or not staged.is_file() or digest(source) != digest(staged):
            errors.append(f"staged license mismatch: {staged.name}")

    try:
        components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
        by_name = {component["name"]: component for component in components}
        if by_name["Vortek Vulkan bridge"].get("revision") != EXPECTED_SOURCE_REVISION:
            errors.append("component manifest Vortek revision mismatch")
        if by_name["Vulkan-Headers"].get("revision") != EXPECTED_HEADERS_REVISION:
            errors.append("component manifest Vulkan-Headers revision mismatch")
    except (KeyError, OSError, tomllib.TOMLDecodeError) as exc:
        errors.append(f"component manifest cannot be verified: {exc}")

    properties = args.ndk / "source.properties"
    if not properties.is_file() or (
        f"Pkg.Revision = {EXPECTED_NDK}" not in properties.read_text(encoding="utf-8")
    ):
        errors.append("NDK revision mismatch")

    if errors:
        print("Vortek guest Android verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(
        "Verified Vortek guest source pins, licenses, manifest, x86-64/Bionic ELF, "
        "ICD exports, direct context/frame fixture, dependencies, stripping, and 16 KiB alignment",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
