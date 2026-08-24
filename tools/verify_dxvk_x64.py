#!/usr/bin/env python3
"""Verify staged source-built DXVK 2.6.1 x64 PE DLLs."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import tarfile
import tomllib
from pathlib import Path

try:
    from build_dxvk_x64 import (
        DXVK_REVISION,
        DXVK_VERSION,
        EXPECTED_DLLS,
        GLSLANG_VERSION,
        LLVM_MINGW_ARCHIVE_SHA256,
        LLVM_MINGW_VERSION,
        LLVM_VERSION,
        MESON_VERSION,
        NINJA_VERSION,
        SOURCE_DATE_EPOCH,
        SUBMODULES,
    )
except ModuleNotFoundError:
    from tools.build_dxvk_x64 import (
        DXVK_REVISION,
        DXVK_VERSION,
        EXPECTED_DLLS,
        GLSLANG_VERSION,
        LLVM_MINGW_ARCHIVE_SHA256,
        LLVM_MINGW_VERSION,
        LLVM_VERSION,
        MESON_VERSION,
        NINJA_VERSION,
        SOURCE_DATE_EPOCH,
        SUBMODULES,
    )


EXPECTED_PATCHED_FILES = {
    "src/dxvk/dxvk_pipemanager.cpp": "aafa9adda4e21dc2481213430075575fb08a648d1e5a7c6611aa7dee9c622a69",
}
EXPECTED_SOURCE_ARCHIVES = {
    ".": "4eb280f1e54a767b06818d5610578d961b181563b8a363835f3b0f2ac0635c6b",
    "include/native/directx": "021d4102f4ed1ef86a508962c8f550b8f54bf49433a6994cff3a6f4ea992fe13",
    "include/spirv": "bbbdf1f65d11a5e6a1f03da5804e555af9c027e76f9dd22135a092f88b8a9b2b",
    "include/vulkan": "9c7585e9b4a212b539201a7f295fe58329025a4a8ca238e1743d3aab2f876a05",
    "subprojects/libdisplay-info": "e341e1f897220f586c95e1843059031633d780ea08800eea023ce3282730dfe7",
}
EXPECTED_BUILD_TOOLS = {
    "glslang": f"Glslang Version: {GLSLANG_VERSION}",
    "llvm": (
        "clang version 22.1.8 (https://github.com/llvm/llvm-project.git "
        "ca7933e47d3a3451d81e72ac174dcb5aa28b59d1)"
    ),
    "meson": MESON_VERSION,
    "ninja": NINJA_VERSION,
}
LICENSE_FILES = {
    "licenses/DXVK-LICENSE": (".", "LICENSE"),
    "licenses/DXVK-DirectX-Headers-COPYING.txt": (
        "include/native/directx",
        "COPYING.MinGW-w64.txt",
    ),
    "licenses/DXVK-SPIRV-Headers-LICENSE": ("include/spirv", "LICENSE"),
    "licenses/DXVK-Vulkan-Headers-LICENSE.md": ("include/vulkan", "LICENSE.md"),
    "licenses/DXVK-libdisplay-info-LICENSE": ("subprojects/libdisplay-info", "LICENSE"),
}
EXPECTED_FILES = {
    "MODIFICATIONS.md",
    "build-manifest.json",
    "licenses/llvm-mingw-LICENSE.TXT",
    *(f"bin/{name}" for name in EXPECTED_DLLS),
    *LICENSE_FILES,
}
CRT_BASE = {
    "api-ms-win-crt-convert-l1-1-0.dll",
    "api-ms-win-crt-environment-l1-1-0.dll",
    "api-ms-win-crt-filesystem-l1-1-0.dll",
    "api-ms-win-crt-heap-l1-1-0.dll",
    "api-ms-win-crt-locale-l1-1-0.dll",
    "api-ms-win-crt-private-l1-1-0.dll",
    "api-ms-win-crt-runtime-l1-1-0.dll",
    "api-ms-win-crt-stdio-l1-1-0.dll",
    "api-ms-win-crt-string-l1-1-0.dll",
}
CRT_EXTENDED = CRT_BASE | {
    "api-ms-win-crt-math-l1-1-0.dll",
    "api-ms-win-crt-multibyte-l1-1-0.dll",
    "api-ms-win-crt-time-l1-1-0.dll",
}
EXPECTED_IMPORTS = {
    "d3d10core.dll": CRT_BASE | {"d3d11.dll", "KERNEL32.dll"},
    "d3d11.dll": CRT_EXTENDED
    | {"ADVAPI32.dll", "dxgi.dll", "GDI32.dll", "KERNEL32.dll", "SETUPAPI.dll", "USER32.dll"},
    "d3d9.dll": CRT_EXTENDED
    | {"ADVAPI32.dll", "GDI32.dll", "KERNEL32.dll", "SETUPAPI.dll", "USER32.dll"},
    "dxgi.dll": CRT_EXTENDED
    | {"ADVAPI32.dll", "KERNEL32.dll", "SETUPAPI.dll", "USER32.dll"},
}
EXPECTED_EXPORTS = {
    "d3d10core.dll": {
        "D3D10CoreCreateDevice",
        "D3D10CoreGetVersion",
        "D3D10CoreRegisterLayers",
    },
    "d3d11.dll": {
        "D3D11CoreCreateDevice",
        "D3D11CreateDevice",
        "D3D11CreateDeviceAndSwapChain",
        "D3D11On12CreateDevice",
    },
    "d3d9.dll": {
        "D3D10CoreCreateDevice",
    },
    "dxgi.dll": {
        "CreateDXGIFactory",
        "CreateDXGIFactory1",
        "CreateDXGIFactory2",
        "DXGIDeclareAdapterRemovalSupport",
        "DXGIGetDebugInterface1",
    },
}
EXPECTED_EXPORTS["d3d9.dll"] = {
    "D3DPERF_BeginEvent",
    "D3DPERF_EndEvent",
    "D3DPERF_GetStatus",
    "D3DPERF_QueryRepeatFrame",
    "D3DPERF_SetMarker",
    "D3DPERF_SetOptions",
    "D3DPERF_SetRegion",
    "DebugSetLevel",
    "DebugSetMute",
    "Direct3D9EnableMaximizedWindowedModeShim",
    "Direct3DCreate9",
    "Direct3DCreate9Ex",
    "Direct3DCreate9On12",
    "Direct3DCreate9On12Ex",
    "Direct3DShaderValidatorCreate9",
    "PSGPError",
    "PSGPSampleTexture",
}


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def output(*args: str | Path) -> str:
    return subprocess.check_output(
        [str(value) for value in args],
        text=True,
        stderr=subprocess.STDOUT,
    )


def parse_imports(value: str) -> set[str]:
    return set(re.findall(r"^Import \{\r?\n  Name: ([^\r\n]+)", value, re.MULTILINE))


def parse_exports(value: str) -> set[str]:
    names = re.findall(
        r"^Export \{\r?\n  Ordinal: \d+\r?\n  Name: ([^\r\n]*)",
        value,
        re.MULTILINE,
    )
    return {name for name in names if name}


def validate_pe(name: str, value: str) -> list[str]:
    errors: list[str] = []
    required_markers = (
        "Format: COFF-x86-64",
        "Arch: x86_64",
        "AddressSize: 64bit",
        "Machine: IMAGE_FILE_MACHINE_AMD64 (0x8664)",
        "Magic: 0x20B",
        "IMAGE_FILE_DLL",
        "IMAGE_FILE_LARGE_ADDRESS_AWARE",
        "IMAGE_DLL_CHARACTERISTICS_DYNAMIC_BASE",
        "IMAGE_DLL_CHARACTERISTICS_HIGH_ENTROPY_VA",
        "IMAGE_DLL_CHARACTERISTICS_NX_COMPAT",
        "TimeDateStamp: 1970-01-01 00:00:00 (0x0)",
        "PointerToSymbolTable: 0x0",
        "SymbolCount: 0",
    )
    for marker in required_markers:
        if marker not in value:
            errors.append(f"{name}: PE marker missing: {marker}")
    imports = parse_imports(value)
    if imports != EXPECTED_IMPORTS[name]:
        errors.append(f"{name}: import set mismatch: {sorted(imports)}")
    exports = parse_exports(value)
    if exports != EXPECTED_EXPORTS[name]:
        errors.append(f"{name}: named export set mismatch: {sorted(exports)}")
    if re.search(r"Name: \.debug(?:_|$)", value):
        errors.append(f"{name}: debug section remains after stripping")
    return errors


def validate_metadata(metadata: dict[str, object], artifacts: dict[str, str]) -> list[str]:
    expected = {
        "architecture": "x86_64",
        "artifacts": artifacts,
        "buildTools": EXPECTED_BUILD_TOOLS,
        "component": "DXVK",
        "disabledFeatures": ["d3d8", "win32", "tests", "linker-build-id"],
        "llvmMingwArchiveSha256": LLVM_MINGW_ARCHIVE_SHA256,
        "llvmMingwVersion": LLVM_MINGW_VERSION,
        "patchedFiles": EXPECTED_PATCHED_FILES,
        "sourceArchives": EXPECTED_SOURCE_ARCHIVES,
        "sourceDateEpoch": SOURCE_DATE_EPOCH,
        "sourceRevision": DXVK_REVISION,
        "stripped": True,
        "version": DXVK_VERSION,
    }
    errors = [
        f"metadata {key} mismatch"
        for key, expected_value in expected.items()
        if metadata.get(key) != expected_value
    ]
    if set(metadata) != set(expected):
        errors.append("metadata field inventory mismatch")
    return errors


def toolchain_license(archive: Path) -> bytes:
    with tarfile.open(archive, mode="r:xz") as value:
        candidates = [member for member in value.getmembers() if member.name.count("/") == 1 and member.name.endswith("/LICENSE.TXT")]
        if len(candidates) != 1:
            raise RuntimeError("llvm-mingw archive license boundary mismatch")
        stream = value.extractfile(candidates[0])
        if stream is None:
            raise RuntimeError("llvm-mingw archive license is unreadable")
        return stream.read()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/dxvk-2.6.1"))
    parser.add_argument(
        "--stage",
        type=Path,
        default=Path("third_party/staged/wine-profile/dxvk/x86_64"),
    )
    parser.add_argument("--llvm-mingw-archive", type=Path, required=True)
    parser.add_argument("--readobj", type=Path, required=True)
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

    artifacts = {
        f"bin/{name}": digest(args.stage / "bin" / name)
        for name in EXPECTED_DLLS
        if (args.stage / "bin" / name).is_file()
    }
    if set(artifacts) != {f"bin/{name}" for name in EXPECTED_DLLS}:
        errors.append("DXVK DLL inventory is incomplete")
    metadata_path = args.stage / "build-manifest.json"
    try:
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        errors.extend(validate_metadata(metadata, artifacts))
    except (json.JSONDecodeError, OSError) as exc:
        errors.append(f"build manifest cannot be verified: {exc}")

    for name in EXPECTED_DLLS:
        dll = args.stage / "bin" / name
        if not dll.is_file():
            continue
        value = output(
            args.readobj,
            "--file-headers",
            "--coff-imports",
            "--coff-exports",
            "--sections",
            dll,
        )
        errors.extend(validate_pe(name, value))

    for staged, (repository, relative) in LICENSE_FILES.items():
        source_license = args.source / repository / relative
        staged_license = args.stage / staged
        if (
            not source_license.is_file()
            or not staged_license.is_file()
            or digest(source_license) != digest(staged_license)
        ):
            errors.append(f"staged license mismatch: {staged}")
    try:
        if digest(args.llvm_mingw_archive) != LLVM_MINGW_ARCHIVE_SHA256:
            errors.append("llvm-mingw archive digest mismatch")
        elif toolchain_license(args.llvm_mingw_archive) != (
            args.stage / "licenses/llvm-mingw-LICENSE.TXT"
        ).read_bytes():
            errors.append("staged llvm-mingw license mismatch")
    except (OSError, RuntimeError, tarfile.TarError) as exc:
        errors.append(f"llvm-mingw archive cannot be verified: {exc}")

    try:
        components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
        dxvk = next(component for component in components if component["name"] == "DXVK")
        if dxvk.get("revision") != DXVK_REVISION or dxvk.get("version") != DXVK_VERSION:
            errors.append("DXVK component manifest pin mismatch")
        for relative, revision in SUBMODULES.items():
            line = output("git", "-C", args.source, "ls-tree", DXVK_REVISION, relative).strip()
            if line != f"160000 commit {revision}\t{relative}":
                errors.append(f"DXVK gitlink mismatch: {relative}")
    except (KeyError, OSError, StopIteration, subprocess.CalledProcessError, tomllib.TOMLDecodeError) as exc:
        errors.append(f"component/source pins cannot be verified: {exc}")

    if errors:
        print("DXVK x64 verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(
        "Verified DXVK/source pins, licenses, deterministic stripped PE32+ x86-64 DLLs, "
        "security flags, imports, exports, and hashes",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
