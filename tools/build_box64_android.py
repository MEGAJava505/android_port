#!/usr/bin/env python3
"""Build the pinned Box64 source for Android arm64-v8a without prebuilts.

The source checkout itself is never modified. The exact Git tree is exported to
an ignored work directory, and two POSIX-shell-only upstream git-header commands
are replaced there with a checked-in CMake helper. Upstream checked-in wrapper
outputs are used with CI=ON to avoid Windows cmd.exe's command-length limit.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tarfile
import tomllib
from pathlib import Path

ABI = "arm64-v8a"
ANDROID_API = 29
COMPONENT_NAME = "Box64"
EXPECTED_NDK = "28.2.13676358"
GIT_HEAD_COMMAND = r'''COMMAND sh -c "echo \\\#define GITREV \\\"$(git rev-parse --short HEAD)\\\">\"${BOX64_ROOT}/src/git_head.h\""'''
REPLACEMENT = '''COMMAND "${CMAKE_COMMAND}"
            "-DOUTPUT=${BOX64_ROOT}/src/git_head.h"
            "-DREVISION=${ANDROID_PORT_BOX64_GITREV}"
            -P "${ANDROID_PORT_BOX64_GIT_HEAD_WRITER}"'''


def run(*args: str | Path, cwd: Path | None = None) -> str:
    command = [str(item) for item in args]
    print("+", " ".join(command), flush=True)
    return subprocess.check_output(command, cwd=cwd, text=True, stderr=subprocess.STDOUT).strip()


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def read_ndk_revision(ndk: Path) -> str | None:
    properties = ndk / "source.properties"
    if not properties.is_file():
        return None
    for line in properties.read_text(encoding="utf-8").splitlines():
        key, separator, value = line.partition("=")
        if separator and key.strip() == "Pkg.Revision":
            return value.strip()
    return None


def sdk_from_local_properties(path: Path) -> Path:
    for line in path.read_text(encoding="utf-8").splitlines():
        key, separator, value = line.partition("=")
        if separator and key.strip() == "sdk.dir":
            decoded = value.strip().replace("\\:", ":").replace("\\\\", "\\")
            return Path(decoded)
    raise RuntimeError("sdk.dir is missing from local.properties")


def export_exact_tree(source: Path, revision: str, destination: Path) -> None:
    archive = (destination.parent / "box64-source.tar").resolve()
    run("git", "archive", "--format=tar", f"--output={archive}", revision, cwd=source)
    destination.mkdir(parents=True)
    try:
        with tarfile.open(archive, "r:") as stream:
            members = stream.getmembers()
            for member in members:
                target = (destination / member.name).resolve()
                if destination.resolve() not in target.parents and target != destination.resolve():
                    raise RuntimeError(f"unsafe Git archive member: {member.name}")
            stream.extractall(destination, filter="data")
    finally:
        archive.unlink(missing_ok=True)


def patch_cmake(source: Path) -> None:
    cmake_file = source / "CMakeLists.txt"
    text = cmake_file.read_text(encoding="utf-8")
    count = text.count(GIT_HEAD_COMMAND)
    if count != 2:
        raise RuntimeError(f"Box64 CMake git-head pattern drifted: expected 2, found {count}")
    cmake_file.write_text(text.replace(GIT_HEAD_COMMAND, REPLACEMENT), encoding="utf-8", newline="\n")


def find_artifact(build: Path) -> Path:
    candidates = [path for path in (build / "box64", build / "box64.exe") if path.is_file()]
    if len(candidates) != 1:
        raise RuntimeError(f"expected one Box64 executable, found {len(candidates)}")
    return candidates[0]


def host_python_executable() -> Path:
    executable = Path(sys.executable)
    if executable.is_file():
        return executable.resolve()
    sibling = executable.parent / "python.exe"
    if sibling.is_file():
        return sibling.resolve()
    raise RuntimeError(f"cannot resolve host Python executable from {sys.executable}")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/box64"))
    parser.add_argument("--work", type=Path, default=Path("runtime-wine/build/box64-source-build"))
    parser.add_argument("--stage", type=Path, default=Path("third_party/staged/box64/android/arm64-v8a"))
    parser.add_argument("--local-properties", type=Path, default=Path("local.properties"))
    parser.add_argument(
        "--git-head-writer",
        type=Path,
        default=Path("runtime-wine/src/main/cpp/cmake/write-box64-git-head.cmake"),
    )
    args = parser.parse_args()

    components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
    component = next(item for item in components if item["name"] == COMPONENT_NAME)
    revision = component["revision"]
    if component.get("ndk_revision") != EXPECTED_NDK:
        raise SystemExit("Box64 manifest NDK revision does not match the build contract")
    if args.work.exists() or args.stage.exists() or args.stage.with_name(args.stage.name + ".partial").exists():
        raise SystemExit("work or stage destination exists; refusing to overwrite")
    actual_revision = run("git", "rev-parse", "HEAD", cwd=args.source)
    if actual_revision != revision:
        raise SystemExit(f"source revision mismatch: expected {revision}, got {actual_revision}")
    for license_file in component.get("license_files", []):
        if not (args.source / license_file).is_file():
            raise SystemExit(f"declared license file is missing: {license_file}")

    sdk = sdk_from_local_properties(args.local_properties).resolve()
    ndk = sdk / "ndk" / EXPECTED_NDK
    if read_ndk_revision(ndk) != EXPECTED_NDK:
        raise SystemExit(f"Android NDK {EXPECTED_NDK} is unavailable")
    cmake = sdk / "cmake" / "3.22.1" / "bin" / ("cmake.exe" if os.name == "nt" else "cmake")
    ninja = sdk / "cmake" / "3.22.1" / "bin" / ("ninja.exe" if os.name == "nt" else "ninja")
    toolchain = ndk / "build" / "cmake" / "android.toolchain.cmake"
    strip = ndk / "toolchains" / "llvm" / "prebuilt" / "windows-x86_64" / "bin" / "llvm-strip.exe"
    writer = args.git_head_writer.resolve()
    for required in (cmake, ninja, toolchain, strip, writer):
        if not required.is_file():
            raise SystemExit(f"required build tool is missing: {required}")

    source_export = args.work / "source"
    build = args.work / "build"
    args.work.mkdir(parents=True)
    export_exact_tree(args.source, revision, source_export)
    patch_cmake(source_export)

    run(
        cmake,
        "-S", source_export.resolve(),
        "-B", build.resolve(),
        "-G", "Ninja",
        f"-DCMAKE_MAKE_PROGRAM={ninja}",
        f"-DCMAKE_TOOLCHAIN_FILE={toolchain}",
        f"-DANDROID_PORT_BOX64_GIT_HEAD_WRITER={writer}",
        f"-DANDROID_PORT_BOX64_GITREV={revision[:7]}",
        f"-DPython3_EXECUTABLE={host_python_executable()}",
        f"-DANDROID_ABI={ABI}",
        f"-DANDROID_PLATFORM=android-{ANDROID_API}",
        "-DANDROID=ON",
        "-DARM64=ON",
        "-DARM_DYNAREC=ON",
        "-DBOX32=OFF",
        "-DNO_LIB_INSTALL=ON",
        "-DNO_CONF_INSTALL=ON",
        "-DCI=ON",
        "-DCMAKE_BUILD_TYPE=Release",
    )
    run(cmake, "--build", build.resolve(), "--target", "box64", "--parallel", str(max(1, os.cpu_count() or 1)))
    artifact = find_artifact(build)

    partial = args.stage.with_name(args.stage.name + ".partial")
    partial.mkdir(parents=True)
    shutil.copy2(artifact, partial / "box64")
    run(strip, "--strip-unneeded", partial / "box64")
    shutil.copy2(args.source / component["license_files"][0], partial / "LICENSE")
    metadata = {
        "schemaVersion": 1,
        "component": COMPONENT_NAME,
        "version": component["version"],
        "revision": revision,
        "abi": ABI,
        "androidApi": ANDROID_API,
        "ndkRevision": EXPECTED_NDK,
        "buildType": "Release",
        "stripped": True,
        "box32": False,
        "artifact": "box64",
        "artifactSha256": digest(partial / "box64"),
        "license": "LICENSE",
        "licenseSha256": digest(partial / "LICENSE"),
        "sourceAdaptation": "exact-pattern CMake git-head writer; CI uses pinned checked-in wrappers",
    }
    (partial / "build-manifest.json").write_text(
        json.dumps(metadata, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
        newline="\n",
    )
    args.stage.parent.mkdir(parents=True, exist_ok=True)
    partial.rename(args.stage)
    print(f"Staged Box64 {revision} for {ABI}: {metadata['artifactSha256']}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except subprocess.CalledProcessError as error:
        print(error.output, file=sys.stderr)
        raise SystemExit(error.returncode)
