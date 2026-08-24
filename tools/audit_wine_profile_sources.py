#!/usr/bin/env python3
"""Fail-closed audit of the first Wine display/graphics/audio/input source profile."""

from __future__ import annotations

import argparse
import hashlib
import subprocess
import sys
import tomllib
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class SourceContract:
    name: str
    version: str
    source: str
    revision: str
    license: str
    cache_name: str | None


CONTRACTS = (
    SourceContract(
        "Winlator Android display reference",
        "11.1.0 app gitlink",
        "https://github.com/brunodev85/winlator-app.git",
        "86b60043afee150b9bd3567d24abe349d8a723c4",
        "LGPL-2.1-only",
        "winlator-app-reference",
    ),
    SourceContract(
        "Vortek Vulkan bridge",
        "2.1 gitlink",
        "https://github.com/brunodev85/vortek.git",
        "ab7329c4b445a4abd9b9af91b8148e1ca41464fa",
        "LGPL-2.1-only",
        "vortek-reference",
    ),
    SourceContract(
        "Gladio OpenGL bridge",
        "1.0 gitlink",
        "https://github.com/brunodev85/gladio.git",
        "eaa2a8d6eda3a1a6af755370ea9fac6cf7792ac3",
        "LGPL-2.1-only",
        "gladio-reference",
    ),
    SourceContract(
        "Vulkan-Headers",
        "1.3.302",
        "https://github.com/KhronosGroup/Vulkan-Headers.git",
        "36872f9062b17b1a30b8ed1d81ca5ea6bb608a72",
        "Apache-2.0 OR MIT",
        "Vulkan-Headers-1.3.302",
    ),
    SourceContract(
        "DXVK",
        "2.6.1",
        "https://github.com/doitsujin/dxvk.git",
        "2b1a284f8453baa2bd193709b67e5183074c74ba",
        "Zlib",
        "dxvk-2.6.1",
    ),
    SourceContract(
        "alsa-lib",
        "1.2.13",
        "https://github.com/alsa-project/alsa-lib.git",
        "785fd327ada6fc1778a2bb21176cb66705eb6b33",
        "LGPL-2.1-or-later",
        "alsa-lib-1.2.13",
    ),
    SourceContract(
        "DXVK mingw-directx-headers submodule",
        "DXVK 2.6.1 gitlink",
        "https://github.com/Joshua-Ashton/mingw-directx-headers.git",
        "9df86f2341616ef1888ae59919feaa6d4fad693d",
        "LGPL-2.1-or-later headers and bundled MinGW-w64 notices",
        "dxvk-2.6.1/include/native/directx",
    ),
    SourceContract(
        "DXVK SPIRV-Headers submodule",
        "DXVK 2.6.1 gitlink",
        "https://github.com/KhronosGroup/SPIRV-Headers.git",
        "8b246ff75c6615ba4532fe4fde20f1be090c3764",
        "MIT",
        "dxvk-2.6.1/include/spirv",
    ),
    SourceContract(
        "DXVK Vulkan-Headers submodule",
        "DXVK 2.6.1 gitlink",
        "https://github.com/KhronosGroup/Vulkan-Headers.git",
        "234c4b7370a8ea3239a214c9e871e4b17c89f4ab",
        "Apache-2.0 OR MIT",
        "dxvk-2.6.1/include/vulkan",
    ),
    SourceContract(
        "DXVK libdisplay-info submodule",
        "DXVK 2.6.1 windows gitlink",
        "https://github.com/doitsujin/libdisplay-info.git",
        "275e6459c7ab1ddd4b125f28d0440716e4888078",
        "MIT",
        "dxvk-2.6.1/subprojects/libdisplay-info",
    ),
)

GITLINKS = {
    "app": CONTRACTS[0].revision,
    "vortek": CONTRACTS[1].revision,
    "gladio": CONTRACTS[2].revision,
}

DXVK_GITLINKS = {
    "include/native/directx": CONTRACTS[6].revision,
    "include/spirv": CONTRACTS[7].revision,
    "include/vulkan": CONTRACTS[8].revision,
    "subprojects/libdisplay-info": CONTRACTS[9].revision,
}

DISPLAY_REQUIRED_FILES = (
    "LICENSE",
    "app/src/main/java/com/winlator/XServerDisplayActivity.java",
    "app/src/main/java/com/winlator/xserver/XServer.java",
    "app/src/main/java/com/winlator/xenvironment/components/XServerComponent.java",
    "app/src/main/java/com/winlator/xenvironment/components/ALSAServerComponent.java",
    "app/src/main/java/com/winlator/xenvironment/components/VortekRendererComponent.java",
    "app/src/main/cpp/winlator/CMakeLists.txt",
    "app/src/main/cpp/vortekrenderer/CMakeLists.txt",
)

SOURCE_MARKERS = {
    "app/src/main/java/com/winlator/XServerDisplayActivity.java": (
        "new XServerComponent(",
        "new ALSAServerComponent(",
        "new VortekRendererComponent(",
    ),
    "app/src/main/java/com/winlator/xenvironment/components/VortekRendererComponent.java": (
        'System.loadLibrary("vortekrenderer")',
        "getWindowHardwareBuffer",
    ),
    "app/src/main/cpp/vortekrenderer/CMakeLists.txt": (
        "-DVK_USE_PLATFORM_ANDROID_KHR",
    ),
}


def load_components(manifest: Path) -> dict[str, dict]:
    values = tomllib.loads(manifest.read_text(encoding="utf-8")).get("component", [])
    return {item["name"]: item for item in values}


def validate_manifest(manifest: Path) -> list[str]:
    components = load_components(manifest)
    errors: list[str] = []
    for contract in CONTRACTS:
        item = components.get(contract.name)
        if item is None:
            errors.append(f"missing profile component: {contract.name}")
            continue
        expected = {
            "version": contract.version,
            "source": contract.source,
            "revision": contract.revision,
            "license": contract.license,
            "pin_required": True,
        }
        for field, value in expected.items():
            if item.get(field) != value:
                errors.append(f"{contract.name}: {field} does not match the audited baseline")
        if not item.get("license_files"):
            errors.append(f"{contract.name}: no license file is declared")
        if item.get("integration_status") not in {"selected-not-acquired", "source-acquired"}:
            errors.append(f"{contract.name}: profile source must not be marked integrated yet")
    return errors


def git_output(repository: Path, *args: str) -> str:
    return subprocess.check_output(
        ["git", "-C", str(repository), *args],
        text=True,
        stderr=subprocess.STDOUT,
    ).strip()


def validate_gitlinks(superproject: Path) -> list[str]:
    errors: list[str] = []
    for path, revision in GITLINKS.items():
        line = git_output(superproject, "ls-tree", "HEAD", path)
        expected = f"160000 commit {revision}\t{path}"
        if line != expected:
            errors.append(f"Winlator gitlink {path} does not match {revision}")
    return errors


def validate_dxvk_gitlinks(dxvk: Path) -> list[str]:
    errors: list[str] = []
    for path, revision in DXVK_GITLINKS.items():
        line = git_output(dxvk, "ls-tree", "HEAD", path)
        expected = f"160000 commit {revision}\t{path}"
        if line != expected:
            errors.append(f"DXVK gitlink {path} does not match {revision}")
    return errors


def validate_checkout(path: Path, component: dict) -> list[str]:
    errors: list[str] = []
    if not path.is_dir():
        return [f"source checkout is missing: {path}"]
    try:
        head = git_output(path, "rev-parse", "HEAD")
    except subprocess.CalledProcessError as error:
        return [f"unable to inspect {path}: {error.output.strip()}"]
    if head != component["revision"]:
        errors.append(f"{path.name}: expected {component['revision']}, got {head}")
    for relative in component["license_files"]:
        license_path = path / relative
        if not license_path.is_file():
            errors.append(f"{path.name}: declared license is missing: {relative}")
    return errors


def validate_display_boundary(root: Path) -> list[str]:
    errors: list[str] = []
    for relative in DISPLAY_REQUIRED_FILES:
        if not (root / relative).is_file():
            errors.append(f"display reference file is missing: {relative}")
    for relative, markers in SOURCE_MARKERS.items():
        path = root / relative
        if not path.is_file():
            continue
        text = path.read_text(encoding="utf-8")
        for marker in markers:
            if marker not in text:
                errors.append(f"display reference marker changed: {relative}: {marker}")
    return errors


def validate_vulkan_headers(root: Path) -> list[str]:
    errors: list[str] = []
    core = root / "include/vulkan/vulkan_core.h"
    icd = root / "include/vulkan/vk_icd.h"
    video = root / "include/vk_video/vulkan_video_codecs_common.h"
    for path in (core, icd, video):
        if not path.is_file():
            errors.append(f"Vulkan-Headers boundary file is missing: {path.relative_to(root)}")
    if core.is_file() and "#define VK_HEADER_VERSION 302" not in core.read_text(encoding="utf-8"):
        errors.append("Vulkan-Headers does not expose exact VK_HEADER_VERSION 302")
    return errors


def audit(manifest: Path, source_root: Path) -> tuple[list[str], list[str]]:
    errors = validate_manifest(manifest)
    notes: list[str] = []
    components = load_components(manifest)
    superproject = source_root / "Winlator"
    if superproject.is_dir():
        errors.extend(validate_gitlinks(superproject))
    else:
        errors.append(f"Winlator superproject checkout is missing: {superproject}")
    dxvk_root = source_root / "dxvk-2.6.1"
    if dxvk_root.is_dir():
        errors.extend(validate_dxvk_gitlinks(dxvk_root))
    else:
        errors.append(f"DXVK checkout is missing: {dxvk_root}")

    for contract in CONTRACTS:
        component = components.get(contract.name)
        if component is None or contract.cache_name is None:
            continue
        checkout = source_root / contract.cache_name
        if component.get("integration_status") == "source-acquired":
            errors.extend(validate_checkout(checkout, component))
            if checkout.is_dir() and component.get("license_files"):
                license_path = checkout / component["license_files"][0]
                if license_path.is_file():
                    digest = hashlib.sha256(license_path.read_bytes()).hexdigest()
                    notes.append(f"{contract.name}: revision={component['revision']} license_sha256={digest}")
        else:
            notes.append(f"{contract.name}: selected-not-acquired revision={component['revision']}")

    display_root = source_root / CONTRACTS[0].cache_name
    if display_root.is_dir():
        errors.extend(validate_display_boundary(display_root))
    vulkan_headers_root = source_root / "Vulkan-Headers-1.3.302"
    if vulkan_headers_root.is_dir():
        errors.extend(validate_vulkan_headers(vulkan_headers_root))
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source-root", type=Path, default=Path("third_party/src"))
    args = parser.parse_args()
    try:
        errors, notes = audit(args.manifest, args.source_root)
    except (OSError, subprocess.CalledProcessError, tomllib.TOMLDecodeError) as error:
        print(f"Wine profile source audit failed: {error}", file=sys.stderr)
        return 1
    if errors:
        print("Wine profile source audit failed:", file=sys.stderr)
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1
    for note in notes:
        print(note)
    print("Wine display/graphics/audio/input source profile audit passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
