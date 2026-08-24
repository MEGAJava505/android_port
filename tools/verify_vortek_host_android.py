#!/usr/bin/env python3
"""Verify the staged ARM64 Android Vortek host renderer."""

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
EXPECTED_ABI = "arm64-v8a"
EXPECTED_SOURCE_REVISION = "86b60043afee150b9bd3567d24abe349d8a723c4"
EXPECTED_HEADERS_REVISION = "36872f9062b17b1a30b8ed1d81ca5ea6bb608a72"
EXPECTED_HEADER_VERSION = 302
EXPECTED_ARTIFACT = "lib/libwine_vortek_host.so"
EXPECTED_EXPORTS = {
    "Java_io_github_megajava505_androidport_runtimewine_"
    "WineVortekHostBridge_nativeInitializeSystemVulkan",
    "Java_io_github_megajava505_androidport_runtimewine_"
    "WineVortekDiagnosticServer_nativeStart",
    "Java_io_github_megajava505_androidport_runtimewine_"
    "WineVortekDiagnosticServer_nativeState",
    "Java_io_github_megajava505_androidport_runtimewine_"
    "WineVortekDiagnosticServer_nativeStop",
}
EXPECTED_NEEDED = {"libandroid.so", "libc.so", "libdl.so", "liblog.so", "libm.so"}
EXPECTED_FILES = {
    "MODIFICATIONS.md",
    "build-manifest.json",
    EXPECTED_ARTIFACT,
    "licenses/Vulkan-Headers-LICENSE.md",
    "licenses/Winlator-LICENSE",
}
EXPECTED_PATCHED_FILES = {
    "android-port-vortek-host/CMakeLists.txt":
        "94c331796c21cdccf28b86398b811e865d99776f5c05ea548c977cb938238b70",
    "android-port-vortek-host/ahb_fd_fail_closed.c":
        "54b18e7b7db53f60542221b4b5af2e185e28eb3165ead67a0ebf84c3b4b54a91",
    "android-port-vortek-host/host_bridge.c":
        "df0eba16c07bada31ba080e2e40c6324d3c31ea34470b80dd3930ae024245401",
    "android-port-vortek-host/host_server.c":
        "93714f11ee682d4e89c8842f0306f65b5627db8b922287178cc1070c44c0cc9d",
    "android-port-vortek-host/shared_memory.c":
        "6bfde6e4d75c293a0a0f7b4597c126d7c76c66cd29ddcc38d826b9a98f569830",
    "app/src/main/cpp/vortekrenderer/include/vk_context.h":
        "4397cad44639926f8fa04e804ba126e633c927d2481d03d8f6efe5a53d48a1b0",
    "app/src/main/cpp/vortekrenderer/include/vortek.h":
        "35124a83d65043f9c60e99568fd4f1cc025bcfecd4b4f096562da50705fd6ab9",
    "app/src/main/cpp/vortekrenderer/src/request_handler.c":
        "03b2b8618a385167e9861ee9656db81769c8a3525ee068623a21425b64449b91",
    "app/src/main/cpp/vortekrenderer/src/vk_context.c":
        "5368cf955cea4925698b9a4b2df3941a3a514aa6254d77b925458f3fef85d5f8",
    "app/src/main/cpp/winlator/include/socket_utils.h":
        "88ea30dbb625564096667726efeeeba5f11fd509e105b1f4104c36ffc09fe3f2",
    "app/src/main/cpp/winlator/include/winlator.h":
        "d89b04450de79368c08d01e914bb523d03aca4908c95a0d8ebeb4a9ed72f2427",
    "app/src/main/cpp/winlator/src/ring_buffer.c":
        "df9bb4b822cca7e083d76dfb9987a38ed98e4e6a9b401155ede822dc0fb0ed02",
}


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


def validate_metadata(metadata: dict[str, object], artifact_sha256: str) -> list[str]:
    expected = {
        "abi": EXPECTED_ABI,
        "androidApi": EXPECTED_API,
        "artifact": EXPECTED_ARTIFACT,
        "artifactSha256": artifact_sha256,
        "component": "Vortek Android host",
        "contextEntryPointsExposed": True,
        "diagnosticServerOnly": True,
        "ndkRevision": EXPECTED_NDK,
        "patchedFiles": EXPECTED_PATCHED_FILES,
        "sourceRevision": EXPECTED_SOURCE_REVISION,
        "stripped": True,
        "systemVulkanOnly": True,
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


def defined_symbols(symbols: str) -> set[str]:
    result: set[str] = set()
    for line in symbols.splitlines():
        match = re.match(
            r"^\s*\d+:\s+\S+\s+\d+\s+\S+\s+\S+\s+\S+\s+(\S+)\s+(\S+)",
            line,
        )
        if match and match.group(1) != "UND":
            result.add(match.group(2).split("@", 1)[0])
    return result


def validate_elf(
    header: str,
    program: str,
    dynamic: str,
    symbols: str,
    sections: str,
    strings: str,
    artifact_size: int,
) -> list[str]:
    errors: list[str] = []
    if "Class:                             ELF64" not in header:
        errors.append("host renderer is not ELF64")
    if "Machine:                           AArch64" not in header:
        errors.append("host renderer is not AArch64")
    if not re.search(r"^\s*Type:\s+DYN\b", header, re.MULTILINE):
        errors.append("host renderer is not an ELF shared object")
    aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
    if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
        errors.append(f"LOAD alignment below 16 KiB: {aligns}")
    stack = next(
        (line for line in program.splitlines() if line.lstrip().startswith("GNU_STACK")),
        "",
    )
    if not stack or re.search(r"\bRWE\b", stack):
        errors.append("host renderer stack is executable or missing")
    needed = set(re.findall(r"Shared library: \[([^]]+)]", dynamic))
    if needed != EXPECTED_NEEDED:
        errors.append(f"shared dependency set mismatch: {sorted(needed)}")
    if "Library soname: [libwine_vortek_host.so]" not in dynamic:
        errors.append("host renderer SONAME mismatch")
    forbidden_needed = {"libvulkan.so", "libadrenotools.so", "libwinlator.so"} & needed
    if forbidden_needed:
        errors.append(f"forbidden linked host dependencies: {sorted(forbidden_needed)}")

    defined = defined_symbols(symbols)
    java_exports = {name for name in defined if name.startswith("Java_")}
    if java_exports != EXPECTED_EXPORTS:
        errors.append(f"JNI export set mismatch: {sorted(java_exports)}")
    if any(name.startswith("Java_com_winlator") for name in defined):
        errors.append("Winlator JNI entry points remain exported")
    if re.search(r"\s\.debug_[A-Za-z0-9_.-]+\s", sections) or re.search(
        r"\s\.symtab\s",
        sections,
    ):
        errors.append("host renderer still contains debug or static symbol sections")
    if artifact_size < 200_000:
        errors.append("host renderer command implementation was linker-eliminated")

    required_strings = {
        "/data/user/0/io.github.megajava505.androidport/",
        "android-port-vortek-diagnostic:SO_PEERCRED:same-UID:single-client",
        "libvulkan.so",
        "Vortek (%s)",
        "/data/user/0/io.github.megajava505.androidport/cache/vortek",
        "vkCreateInstance",
    }
    missing_strings = sorted(value for value in required_strings if value not in strings)
    if missing_strings:
        errors.append(f"compiled host implementation markers missing: {missing_strings}")
    forbidden_strings = (
        "/data/data/com.winlator",
        "Java_com_winlator",
        "adrenotools_open_libvulkan",
    )
    found_forbidden = sorted(value for value in forbidden_strings if value in strings)
    if found_forbidden:
        errors.append(f"forbidden imported host markers remain: {found_forbidden}")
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
        default=Path("third_party/staged/wine-profile/vortek-host/arm64-v8a"),
    )
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--strings", type=Path, required=True)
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
    metadata_path = args.stage / "build-manifest.json"
    if artifact.is_file() and metadata_path.is_file():
        try:
            metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
            errors.extend(validate_metadata(metadata, digest(artifact)))
            archive_sha256 = source_archive_digest(
                args.source_root / "winlator-app-reference",
                EXPECTED_SOURCE_REVISION,
            )
            if metadata.get("sourceArchiveSha256") != archive_sha256:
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
                run(args.strings, artifact),
                artifact.stat().st_size,
            ),
        )
    else:
        errors.append("host renderer artifact or build manifest is missing")

    license_pairs = (
        (
            args.source_root / "winlator-app-reference/LICENSE",
            args.stage / "licenses/Winlator-LICENSE",
        ),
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
        if by_name["Winlator Android display reference"].get("revision") != EXPECTED_SOURCE_REVISION:
            errors.append("component manifest Winlator revision mismatch")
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
        print("Vortek host Android verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(
        "Verified Vortek host source pins, licenses, manifest, full ARM64/Bionic ELF, "
        "bounded diagnostic JNI surface, system-Vulkan-only dependencies, stripping and "
        "16 KiB alignment",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
