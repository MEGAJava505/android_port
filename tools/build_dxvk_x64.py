#!/usr/bin/env python3
"""Build pinned DXVK 2.6.1 x64 PE DLLs with pinned llvm-mingw."""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import posixpath
import shutil
import subprocess
import tarfile
import tempfile
import tomllib
from pathlib import Path, PurePosixPath


DXVK_REVISION = "2b1a284f8453baa2bd193709b67e5183074c74ba"
DXVK_VERSION = "2.6.1"
LLVM_MINGW_VERSION = "20260616"
LLVM_VERSION = "22.1.8"
LLVM_MINGW_ARCHIVE_SHA256 = "534b92e067b22a6b4441f48ae9240a3341b17825d04d577eab0cf85c44b4deda"
MESON_VERSION = "1.10.1"
NINJA_VERSION = "1.13.2"
GLSLANG_VERSION = "11:16.2.0"
SOURCE_DATE_EPOCH = "1744024224"
EXPECTED_DLLS = ("d3d9.dll", "d3d10core.dll", "d3d11.dll", "dxgi.dll")
SUBMODULES = {
    "include/native/directx": "9df86f2341616ef1888ae59919feaa6d4fad693d",
    "include/spirv": "8b246ff75c6615ba4532fe4fde20f1be090c3764",
    "include/vulkan": "234c4b7370a8ea3239a214c9e871e4b17c89f4ab",
    "subprojects/libdisplay-info": "275e6459c7ab1ddd4b125f28d0440716e4888078",
}
LICENSES = {
    "DXVK-LICENSE": (".", "LICENSE"),
    "DXVK-DirectX-Headers-COPYING.txt": ("include/native/directx", "COPYING.MinGW-w64.txt"),
    "DXVK-SPIRV-Headers-LICENSE": ("include/spirv", "LICENSE"),
    "DXVK-Vulkan-Headers-LICENSE.md": ("include/vulkan", "LICENSE.md"),
    "DXVK-libdisplay-info-LICENSE": ("subprojects/libdisplay-info", "LICENSE"),
}


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def output(*args: str | Path, cwd: Path | None = None, env: dict[str, str] | None = None) -> str:
    return subprocess.check_output(
        [str(value) for value in args],
        cwd=cwd,
        env=env,
        text=True,
        stderr=subprocess.STDOUT,
    ).strip()


def run(*args: str | Path, cwd: Path | None = None, env: dict[str, str] | None = None) -> None:
    subprocess.check_call([str(value) for value in args], cwd=cwd, env=env)


def git_output(repository: Path, *args: str) -> str:
    return output("git", "-C", repository, *args)


def git_status(repository: Path) -> str:
    # The ignored cache may have been populated by Windows Git with CRLF
    # checkout filters. Source input still comes only from exact Git objects.
    return output("git", "-c", "core.autocrlf=true", "-C", repository, "status", "--porcelain")


def validate_source(source: Path, manifest: Path) -> None:
    components = tomllib.loads(manifest.read_text(encoding="utf-8"))["component"]
    dxvk = next(component for component in components if component["name"] == "DXVK")
    if dxvk.get("version") != DXVK_VERSION or dxvk.get("revision") != DXVK_REVISION:
        raise RuntimeError("DXVK component manifest pin mismatch")
    if git_output(source, "rev-parse", "HEAD") != DXVK_REVISION:
        raise RuntimeError("DXVK source revision mismatch")
    if git_status(source):
        raise RuntimeError("DXVK source checkout or submodule state is modified")
    for relative, revision in SUBMODULES.items():
        tree = git_output(source, "ls-tree", DXVK_REVISION, relative)
        expected = f"160000 commit {revision}\t{relative}"
        if tree != expected:
            raise RuntimeError(f"DXVK gitlink mismatch: {relative}")
        repository = source / relative
        if not repository.is_dir() or git_output(repository, "rev-parse", "HEAD") != revision:
            raise RuntimeError(f"DXVK submodule checkout mismatch: {relative}")
        if git_status(repository):
            raise RuntimeError(f"DXVK submodule is modified: {relative}")
    for _, (repository, relative) in LICENSES.items():
        if not (source / repository / relative).is_file():
            raise RuntimeError(f"DXVK license boundary is missing: {repository}/{relative}")


def safe_git_export(repository: Path, revision: str, destination: Path) -> str:
    archive = subprocess.check_output(
        ["git", "-C", str(repository), "archive", "--format=tar", revision],
        stderr=subprocess.STDOUT,
    )
    archive_sha256 = hashlib.sha256(archive).hexdigest()
    destination.mkdir(parents=True, exist_ok=True)
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:") as value:
        for member in value.getmembers():
            parts = PurePosixPath(member.name).parts
            if member.name.startswith(("/", "\\")) or ".." in parts or not (
                member.isdir() or member.isfile()
            ):
                raise RuntimeError(f"unsafe Git archive member: {member.name}")
        value.extractall(destination, filter="data")
    return archive_sha256


def export_source(source: Path, destination: Path) -> dict[str, str]:
    archives = {".": safe_git_export(source, DXVK_REVISION, destination)}
    for relative, revision in SUBMODULES.items():
        archives[relative] = safe_git_export(source / relative, revision, destination / relative)
    return archives


def apply_llvm22_compatibility(source: Path) -> dict[str, str]:
    """Apply the minimal upstream key tuple fix required by libc++ 22."""
    relative = "src/dxvk/dxvk_pipemanager.cpp"
    path = source / relative
    old = """    auto iter = m_shaderLibraries.emplace(
      std::piecewise_construct,
      std::tuple(),
      std::tuple(m_device, this, key, layout));"""
    new = """    auto iter = m_shaderLibraries.emplace(
      std::piecewise_construct,
      std::tuple(key),
      std::tuple(m_device, this, key, layout));"""
    value = path.read_text(encoding="utf-8")
    if value.count(old) != 1:
        raise RuntimeError("DXVK LLVM 22 compatibility marker drifted")
    path.write_text(value.replace(old, new), encoding="utf-8", newline="\n")
    return {relative: digest(path)}


def safe_extract_toolchain(archive: Path, destination: Path) -> Path:
    with tarfile.open(archive, mode="r:xz") as value:
        members = value.getmembers()
        roots: set[str] = set()
        for member in members:
            parts = PurePosixPath(member.name).parts
            if not parts or member.name.startswith(("/", "\\")) or ".." in parts:
                raise RuntimeError(f"unsafe llvm-mingw archive member: {member.name}")
            roots.add(parts[0])
            if member.ischr() or member.isblk() or member.isfifo():
                raise RuntimeError(f"unsupported llvm-mingw archive member: {member.name}")
            if member.issym():
                target = posixpath.normpath(posixpath.join(posixpath.dirname(member.name), member.linkname))
                if target == ".." or target.startswith("../") or not target.startswith(parts[0] + "/"):
                    raise RuntimeError(f"unsafe llvm-mingw symlink: {member.name}")
            if member.islnk():
                target = posixpath.normpath(member.linkname)
                if target == ".." or target.startswith("../") or not target.startswith(parts[0] + "/"):
                    raise RuntimeError(f"unsafe llvm-mingw hardlink: {member.name}")
        if len(roots) != 1:
            raise RuntimeError("llvm-mingw archive must contain one top-level directory")
        value.extractall(destination, filter="data")
    return destination / next(iter(roots))


def validate_tools(env: dict[str, str]) -> dict[str, str]:
    versions = {
        "meson": output("meson", "--version", env=env),
        "ninja": output("ninja", "--version", env=env),
        "glslang": output("glslangValidator", "--version", env=env).splitlines()[0],
        "llvm": output("x86_64-w64-mingw32-gcc", "--version", env=env).splitlines()[0],
    }
    if versions["meson"] != MESON_VERSION:
        raise RuntimeError(f"Meson {MESON_VERSION} is required")
    if versions["ninja"] != NINJA_VERSION:
        raise RuntimeError(f"Ninja {NINJA_VERSION} is required")
    if GLSLANG_VERSION not in versions["glslang"]:
        raise RuntimeError(f"glslang {GLSLANG_VERSION} is required")
    if LLVM_VERSION not in versions["llvm"]:
        raise RuntimeError(f"llvm-mingw LLVM {LLVM_VERSION} is required")
    return versions


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/dxvk-2.6.1"))
    parser.add_argument("--llvm-mingw-archive", type=Path, required=True)
    parser.add_argument("--work", type=Path, default=Path("/tmp/android-port-dxvk-source-build"))
    parser.add_argument(
        "--stage",
        type=Path,
        default=Path("third_party/staged/wine-profile/dxvk/x86_64"),
    )
    parser.add_argument("--jobs", type=int, default=max(1, os.cpu_count() or 1))
    args = parser.parse_args()
    if os.name != "posix":
        raise SystemExit("DXVK source builds must run inside Linux or WSL")
    if args.jobs < 1:
        raise SystemExit("--jobs must be positive")
    if args.work.exists() or args.stage.exists():
        raise RuntimeError("work or stage destination already exists; refusing to overwrite")
    validate_source(args.source, args.manifest)
    if digest(args.llvm_mingw_archive) != LLVM_MINGW_ARCHIVE_SHA256:
        raise RuntimeError("llvm-mingw archive SHA-256 mismatch")

    args.work.mkdir(parents=True)
    toolchain = safe_extract_toolchain(args.llvm_mingw_archive, args.work / "toolchain")
    source_export = args.work / "source"
    source_archives = export_source(args.source, source_export)
    patched_files = apply_llvm22_compatibility(source_export)
    env = os.environ.copy()
    env["PATH"] = os.pathsep.join((str(toolchain / "bin"), env.get("PATH", "")))
    env["SOURCE_DATE_EPOCH"] = SOURCE_DATE_EPOCH
    versions = validate_tools(env)

    build = args.work / "build"
    install = args.work / "install"
    run(
        "meson",
        "setup",
        "--cross-file", source_export / "build-win64.txt",
        "--buildtype", "release",
        "--prefix", install,
        "--strip",
        "--bindir", "x64",
        "--libdir", "x64",
        "-Db_ndebug=if-release",
        "-Dbuild_id=false",
        "-Dc_link_args=-Wl,--no-insert-timestamp",
        "-Dcpp_link_args=-Wl,--no-insert-timestamp",
        "-Denable_d3d8=false",
        build,
        source_export,
        env=env,
    )
    run("ninja", "-C", build, f"-j{args.jobs}", "install", env=env)
    installed = install / "x64"
    actual_dlls = tuple(sorted(path.name for path in installed.glob("*.dll")))
    if actual_dlls != tuple(sorted(EXPECTED_DLLS)):
        raise RuntimeError(f"DXVK DLL inventory mismatch: {actual_dlls}")

    args.stage.parent.mkdir(parents=True, exist_ok=True)
    partial = Path(tempfile.mkdtemp(prefix=args.stage.name + ".partial-", dir=args.stage.parent))
    try:
        bin_dir = partial / "bin"
        license_dir = partial / "licenses"
        bin_dir.mkdir()
        license_dir.mkdir()
        for name in EXPECTED_DLLS:
            shutil.copy2(installed / name, bin_dir / name)
        for output_name, (repository, relative) in LICENSES.items():
            shutil.copy2(args.source / repository / relative, license_dir / output_name)
        toolchain_license = toolchain / "LICENSE.TXT"
        if not toolchain_license.is_file():
            raise RuntimeError("llvm-mingw combined license is missing")
        shutil.copy2(toolchain_license, license_dir / "llvm-mingw-LICENSE.TXT")
        modifications = (
            "Exact DXVK 2.6.1 source and exact gitlink exports.\n"
            "Build-only guarded backport changes the null-FS map key from an empty tuple\n"
            "to std::tuple(key), matching current upstream and libc++ 22 requirements.\n"
            "Built x86_64 PE D3D9/D3D10/D3D11/DXGI DLLs with pinned llvm-mingw.\n"
            "D3D8, linker build IDs, 32-bit binaries, tests and development archives are excluded.\n"
            "PE timestamps are suppressed and SOURCE_DATE_EPOCH is pinned to the DXVK commit.\n"
        )
        (partial / "MODIFICATIONS.md").write_text(modifications, encoding="utf-8", newline="\n")
        manifest = {
            "architecture": "x86_64",
            "artifacts": {
                f"bin/{name}": digest(bin_dir / name)
                for name in EXPECTED_DLLS
            },
            "buildTools": versions,
            "component": "DXVK",
            "disabledFeatures": ["d3d8", "win32", "tests", "linker-build-id"],
            "llvmMingwArchiveSha256": LLVM_MINGW_ARCHIVE_SHA256,
            "llvmMingwVersion": LLVM_MINGW_VERSION,
            "patchedFiles": patched_files,
            "sourceArchives": source_archives,
            "sourceRevision": DXVK_REVISION,
            "sourceDateEpoch": SOURCE_DATE_EPOCH,
            "stripped": True,
            "version": DXVK_VERSION,
        }
        (partial / "build-manifest.json").write_text(
            json.dumps(manifest, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
            newline="\n",
        )
        partial.replace(args.stage)
    except BaseException:
        shutil.rmtree(partial, ignore_errors=True)
        raise
    print(f"Built DXVK x64 profile: {args.stage}")
    for name in EXPECTED_DLLS:
        print(f"{name} sha256={digest(args.stage / 'bin' / name)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
