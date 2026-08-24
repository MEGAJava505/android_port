#!/usr/bin/env python3
"""Audit the exact Vortek guest/Android-host protocol boundary before building it."""

from __future__ import annotations

import hashlib
import subprocess
import sys
from pathlib import Path


VORTEK_REVISION = "ab7329c4b445a4abd9b9af91b8148e1ca41464fa"
WINLATOR_APP_REVISION = "86b60043afee150b9bd3567d24abe349d8a723c4"
VULKAN_HEADERS_REVISION = "36872f9062b17b1a30b8ed1d81ca5ea6bb608a72"
VULKAN_HEADER_VERSION = 302

MIRRORED_PROTOCOL_FILES = (
    ("include/request_codes.h", "app/src/main/cpp/vortekrenderer/include/request_codes.h"),
    ("include/vortek_serializer.h", "app/src/main/cpp/vortekrenderer/include/vortek_serializer.h"),
    ("include/vk_object.h", "app/src/main/cpp/vortekrenderer/include/vk_object.h"),
    ("include/vortek.h", "app/src/main/cpp/vortekrenderer/include/vortek.h"),
    ("include/events.h", "app/src/main/cpp/winlator/include/events.h"),
    ("include/ring_buffer.h", "app/src/main/cpp/winlator/include/ring_buffer.h"),
    ("include/arrays.h", "app/src/main/cpp/winlator/include/arrays.h"),
    ("include/socket_utils.h", "app/src/main/cpp/winlator/include/socket_utils.h"),
    ("include/thread_pool.h", "app/src/main/cpp/winlator/include/thread_pool.h"),
    ("include/time_utils.h", "app/src/main/cpp/winlator/include/time_utils.h"),
    ("include/winlator.h", "app/src/main/cpp/winlator/include/winlator.h"),
    ("src/arrays.c", "app/src/main/cpp/winlator/src/arrays.c"),
    ("src/ring_buffer.c", "app/src/main/cpp/winlator/src/ring_buffer.c"),
)

REQUIRED_MARKERS = {
    "vortek:CMakeLists.txt": (
        "src/vulkan_calls.c",
        "-DVK_USE_PLATFORM_XLIB_KHR",
    ),
    "vortek:src/main.c": (
        "REQUEST_CODE_CREATE_CONTEXT",
        "recv_fds(serverFd, shmFds, &numFds, NULL, 0)",
    ),
    "vortek:include/vortek.h": (
        '#define VORTEK_SERVER_PATH "/data/data/com.winlator/files/rootfs/tmp/.vortek/V0"',
        "SERVER_RING_BUFFER_SIZE 4194304",
        "CLIENT_RING_BUFFER_SIZE 262144",
    ),
    "app:app/src/main/cpp/vortekrenderer/CMakeLists.txt": (
        "src/request_handler.c",
        "src/xwindow_swapchain.c",
        "-DVK_USE_PLATFORM_ANDROID_KHR",
    ),
    "app:app/src/main/java/com/winlator/xenvironment/components/VortekRendererComponent.java": (
        "createVkContext(client.fd, options)",
        "getWindowHardwareBuffer",
        "updateWindowContent",
    ),
}


def git_output(repository: Path, *args: str) -> str:
    return subprocess.check_output(
        ["git", "-C", str(repository), *args],
        text=True,
        stderr=subprocess.STDOUT,
    ).strip()


def validate_mirrors(guest: Path, app: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    for guest_relative, app_relative in MIRRORED_PROTOCOL_FILES:
        guest_file = guest / guest_relative
        app_file = app / app_relative
        if not guest_file.is_file() or not app_file.is_file():
            errors.append(f"Vortek protocol file missing: {guest_relative} / {app_relative}")
            continue
        guest_bytes = guest_file.read_bytes()
        app_bytes = app_file.read_bytes()
        if guest_bytes != app_bytes:
            errors.append(f"Vortek guest/host protocol drift: {guest_relative}")
            continue
        digest = hashlib.sha256(guest_bytes).hexdigest()
        notes.append(f"{guest_relative}: sha256={digest}")
    return errors, notes


def validate_markers(guest: Path, app: Path) -> list[str]:
    errors: list[str] = []
    for key, markers in REQUIRED_MARKERS.items():
        source, relative = key.split(":", 1)
        path = (guest if source == "vortek" else app) / relative
        if not path.is_file():
            errors.append(f"Vortek boundary file missing: {key}")
            continue
        value = path.read_text(encoding="utf-8")
        for marker in markers:
            if marker not in value:
                errors.append(f"Vortek boundary marker changed: {key}: {marker}")
    return errors


def audit(source_root: Path) -> tuple[list[str], list[str]]:
    guest = source_root / "vortek-reference"
    app = source_root / "winlator-app-reference"
    headers = source_root / "Vulkan-Headers-1.3.302"
    errors: list[str] = []
    notes: list[str] = []
    repositories = (
        (guest, VORTEK_REVISION, "Vortek guest"),
        (app, WINLATOR_APP_REVISION, "Winlator app host"),
        (headers, VULKAN_HEADERS_REVISION, "Vulkan-Headers"),
    )
    for path, revision, label in repositories:
        if not path.is_dir():
            errors.append(f"{label} checkout missing: {path}")
            continue
        if git_output(path, "rev-parse", "HEAD") != revision:
            errors.append(f"{label} revision mismatch")
        if git_output(path, "status", "--porcelain"):
            errors.append(f"{label} checkout is modified")
    mirror_errors, mirror_notes = validate_mirrors(guest, app)
    errors.extend(mirror_errors)
    notes.extend(mirror_notes)
    errors.extend(validate_markers(guest, app))
    core = headers / "include/vulkan/vulkan_core.h"
    if not core.is_file() or f"#define VK_HEADER_VERSION {VULKAN_HEADER_VERSION}" not in core.read_text(
        encoding="utf-8",
    ):
        errors.append("Vulkan-Headers version does not match Vortek header 302")
    return errors, notes


def main() -> int:
    source_root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("third_party/src")
    try:
        errors, notes = audit(source_root)
    except (OSError, subprocess.CalledProcessError) as error:
        print(f"Vortek profile contract audit failed: {error}")
        return 1
    if errors:
        print("Vortek profile contract audit failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    for note in notes:
        print(note)
    print("Verified exact byte-identical Vortek guest/host protocol boundary")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
