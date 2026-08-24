#!/usr/bin/env python3
"""Build and stage the pinned headless Wine/Box64 Android baseline.

Run this script inside Linux or WSL. Wine's Unix side is compiled for Android
x86_64/Bionic with NDK r28c, while PE files are compiled with the separately
pinned llvm-mingw toolchain. Box64 is copied from its already verified Android
arm64-v8a staging directory. No upstream source checkout is modified.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tarfile
import tomllib
from pathlib import Path

ANDROID_API = 29
BUNDLE_ID = "wine-box64-arm64-baseline-1"
BUNDLE_MAGIC = "android-port-wine-bundle-v1"
EXPECTED_NDK = "28.2.13676358"
LLVM_MINGW_VERSION = "20260616"
LLVM_VERSION = "22.1.8"
LLVM_MINGW_ARCHIVE_SHA256 = "534b92e067b22a6b4441f48ae9240a3341b17825d04d577eab0cf85c44b4deda"
WINLATOR_REFERENCE_REVISION = "6b829aaea5ba5b264364c7cc060c3a7b2ac83771"
TARGET_CFLAGS = "-D_GNU_SOURCE -include strings.h -g -O2"
EXECUTABLE_PATHS = {
    "bin/box64",
    "wine/bin/wine64",
    "wine/bin/wineserver",
    "wine/lib/wine/x86_64-unix/wine",
    "wine/lib/wine/x86_64-unix/wine-preloader",
}
HOST_CONFIGURE_ARGS = (
    "--disable-tests",
    "--enable-win64",
    "--without-x",
    "--without-wayland",
    "--without-vulkan",
    "--without-opengl",
    "--without-gstreamer",
    "--without-alsa",
    "--without-pulse",
    "--without-freetype",
)
TARGET_CONFIGURE_ARGS = (
    "--host=x86_64-linux-android",
    "--prefix=/wine",
    "--disable-tests",
    "--enable-win64",
    "--without-x",
    "--without-wayland",
    "--without-vulkan",
    "--without-opengl",
    "--without-gstreamer",
    "--without-alsa",
    "--without-pulse",
    "--without-freetype",
)


def run(*args: str | Path, cwd: Path | None = None, env: dict[str, str] | None = None) -> None:
    command = [str(item) for item in args]
    print("+", " ".join(command), flush=True)
    subprocess.run(command, cwd=cwd, env=env, check=True)


def output(*args: str | Path, cwd: Path | None = None, env: dict[str, str] | None = None) -> str:
    return subprocess.check_output(
        [str(item) for item in args], cwd=cwd, env=env, text=True, stderr=subprocess.STDOUT,
    ).strip()


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def component(manifest: Path, name: str) -> dict[str, object]:
    items = tomllib.loads(manifest.read_text(encoding="utf-8"))["component"]
    return next(item for item in items if item["name"] == name)


def ndk_revision(ndk: Path) -> str | None:
    properties = ndk / "source.properties"
    if not properties.is_file():
        return None
    for line in properties.read_text(encoding="utf-8").splitlines():
        key, separator, value = line.partition("=")
        if separator and key.strip() == "Pkg.Revision":
            return value.strip()
    return None


def prepend_path(base: dict[str, str], *directories: Path) -> dict[str, str]:
    result = dict(base)
    prefix = os.pathsep.join(str(path.resolve()) for path in directories)
    result["PATH"] = prefix + os.pathsep + base.get("PATH", "")
    return result


def target_environment(
    base: dict[str, str], ndk: Path, llvm_mingw: Path, flex: Path,
) -> dict[str, str]:
    ndk_bin = ndk / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "bin"
    result = prepend_path(base, flex.parent, llvm_mingw / "bin", ndk_bin)
    result.update(
        {
            "CC": "x86_64-linux-android29-clang",
            "CXX": "x86_64-linux-android29-clang++",
            "AR": "llvm-ar",
            "RANLIB": "llvm-ranlib",
            "STRIP": "llvm-strip",
            "CFLAGS": TARGET_CFLAGS,
            "x86_64_CC": "x86_64-w64-mingw32-gcc",
            # Wine 11.0's legacy Android graphics driver no longer matches the
            # current user-driver ABI. This baseline is deliberately headless.
            "enable_wineandroid_drv": "no",
        },
    )
    return result


def target_configure_args(host_build: Path) -> tuple[str, ...]:
    return (
        *TARGET_CONFIGURE_ARGS[:2],
        f"--with-wine-tools={host_build.resolve()}",
        *TARGET_CONFIGURE_ARGS[2:],
    )


def export_exact_tree(source: Path, revision: str, destination: Path) -> None:
    archive = destination.parent / "wine-source.tar"
    run("git", "archive", "--format=tar", f"--output={archive}", revision, cwd=source)
    destination.mkdir(parents=True)
    try:
        with tarfile.open(archive, "r:") as stream:
            root = destination.resolve()
            for member in stream.getmembers():
                target = (destination / member.name).resolve()
                if target != root and root not in target.parents:
                    raise RuntimeError(f"unsafe Git archive member: {member.name}")
            stream.extractall(destination, filter="data")
    finally:
        archive.unlink(missing_ok=True)


def git_blob(source: Path, revision: str, relative_path: str) -> bytes:
    return subprocess.check_output(["git", "show", f"{revision}:{relative_path}"], cwd=source)


def validate_inputs(args: argparse.Namespace) -> tuple[dict[str, object], dict[str, object]]:
    wine = component(args.manifest, "Wine")
    box64 = component(args.manifest, "Box64")
    actual_wine = output("git", "rev-parse", "HEAD", cwd=args.source)
    if actual_wine != wine["revision"]:
        raise RuntimeError(f"Wine source revision mismatch: expected {wine['revision']}, got {actual_wine}")
    if ndk_revision(args.ndk) != EXPECTED_NDK or wine.get("ndk_revision") != EXPECTED_NDK:
        raise RuntimeError(f"Android NDK {EXPECTED_NDK} is required by the Wine build contract")
    if digest(args.llvm_mingw_archive) != LLVM_MINGW_ARCHIVE_SHA256:
        raise RuntimeError("llvm-mingw archive SHA-256 mismatch")
    compiler = args.llvm_mingw / "bin" / "x86_64-w64-mingw32-gcc"
    if not compiler.exists() or LLVM_VERSION not in output(compiler, "--version"):
        raise RuntimeError(f"llvm-mingw {LLVM_MINGW_VERSION} / LLVM {LLVM_VERSION} is required")
    if not args.flex.exists() or "2.6.4" not in output(args.flex, "--version"):
        raise RuntimeError("flex 2.6.4 is required")
    box_manifest_path = args.box64_stage / "build-manifest.json"
    box_binary = args.box64_stage / "box64"
    box_license = args.box64_stage / "LICENSE"
    if not all(path.is_file() for path in (box_manifest_path, box_binary, box_license)):
        raise RuntimeError("verified Box64 staging is incomplete")
    box_manifest = json.loads(box_manifest_path.read_text(encoding="utf-8"))
    if (
        box_manifest.get("revision") != box64["revision"]
        or box_manifest.get("artifactSha256") != digest(box_binary)
        or box_manifest.get("ndkRevision") != EXPECTED_NDK
        or box_manifest.get("abi") != "arm64-v8a"
    ):
        raise RuntimeError("Box64 staged provenance mismatch")
    return wine, box64


def build_wine(args: argparse.Namespace, revision: str) -> Path:
    if args.work.exists():
        raise RuntimeError(f"work destination exists; refusing to overwrite: {args.work}")
    source_export = args.work / "source"
    host_build = args.work / "host-build"
    target_build = args.work / "android-x86_64-build"
    install_root = args.work / "install"
    args.work.mkdir(parents=True)
    export_exact_tree(args.source, revision, source_export)

    host_build.mkdir()
    host_env = prepend_path(os.environ, args.flex.parent)
    run(source_export / "configure", *HOST_CONFIGURE_ARGS, cwd=host_build, env=host_env)
    run("make", f"-j{args.jobs}", "__tooldeps__", cwd=host_build, env=host_env)

    target_build.mkdir()
    target_env = target_environment(os.environ, args.ndk, args.llvm_mingw, args.flex)
    run(
        source_export / "configure",
        *target_configure_args(host_build),
        cwd=target_build,
        env=target_env,
    )
    run("make", f"-j{args.jobs}", cwd=target_build, env=target_env)
    run("make", "install-lib", f"DESTDIR={install_root.resolve()}", cwd=target_build, env=target_env)
    return install_root / "wine"


def validate_reused_install(args: argparse.Namespace, install_root: Path) -> None:
    required = (
        install_root / "x86_64" / "bin" / "wineserver",
        install_root / "x86_64" / "lib" / "wine" / "x86_64-unix" / "wine",
        install_root / "x86_64" / "lib" / "wine" / "x86_64-unix" / "ntdll.so",
        install_root / "x86_64" / "lib" / "wine" / "x86_64-windows" / "ntdll.dll",
        install_root / "x86_64" / "lib" / "wine" / "x86_64-windows" / "kernel32.dll",
        install_root / "x86_64" / "lib" / "wine" / "x86_64-windows" / "cmd.exe",
        install_root / "share" / "wine" / "wine.inf",
    )
    missing = [str(path) for path in required if not path.is_file()]
    if missing:
        raise RuntimeError(f"reused Wine install is incomplete: {missing[0]}")
    if args.target_build is None:
        raise RuntimeError("--target-build is required with --from-install-root")
    makefile = args.target_build / "Makefile"
    if not makefile.is_file():
        raise RuntimeError("reused target build provenance is missing")
    make_text = makefile.read_text(encoding="utf-8", errors="replace")
    checks = (
        "CC = x86_64-linux-android29-clang -m64",
        "x86_64_CC = x86_64-w64-mingw32-gcc",
        f"CFLAGS = {TARGET_CFLAGS}",
    )
    if any(value not in make_text for value in checks):
        raise RuntimeError("reused target build toolchain configuration mismatch")
    disabled_line = next(
        (line for line in make_text.splitlines() if line.startswith("DISABLED_SUBDIRS =")), "",
    )
    if "dlls/wineandroid.drv" not in disabled_line:
        raise RuntimeError("reused target build did not record the headless wineandroid contract")


def copy_regular_tree(source: Path, destination: Path) -> None:
    if not source.is_dir():
        raise RuntimeError(f"install tree is missing: {source}")
    for path in sorted(source.rglob("*")):
        relative = path.relative_to(source)
        target = destination / relative
        if path.is_symlink():
            raise RuntimeError(f"symlink rejected while normalizing Wine install: {path}")
        if path.is_dir():
            target.mkdir(parents=True, exist_ok=True)
        elif path.is_file():
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, target)
        else:
            raise RuntimeError(f"unsupported file type in Wine install: {path}")


def is_elf(path: Path) -> bool:
    with path.open("rb") as stream:
        return stream.read(4) == b"\x7fELF"


def safe_relative(path: Path, root: Path) -> str:
    value = path.relative_to(root).as_posix()
    if len(value) > 240 or not re.fullmatch(r"[A-Za-z0-9._+/-]+", value):
        raise RuntimeError(f"bundle path violates the runtime contract: {value}")
    if any(part in {"", ".", ".."} for part in value.split("/")):
        raise RuntimeError(f"unsafe bundle path: {value}")
    return value


def write_inventory(root: Path, revisions: dict[str, str]) -> tuple[int, int]:
    files = [path for path in root.rglob("*") if path.is_file()]
    entries: list[str] = []
    total = 0
    for path in sorted(files, key=lambda item: item.relative_to(root).as_posix()):
        relative = safe_relative(path, root)
        mode = "x" if relative in EXECUTABLE_PATHS else "r"
        entries.append(f"file={digest(path)}\t{mode}\t{relative}")
        total += path.stat().st_size
    lines = [
        BUNDLE_MAGIC,
        f"bundleId={BUNDLE_ID}",
        "hostAbi=arm64-v8a",
        "guestArchitectures=x86_64",
        f"wineRevision={revisions['wine']}",
        f"box64Revision={revisions['box64']}",
        f"winlatorReferenceRevision={WINLATOR_REFERENCE_REVISION}",
        *entries,
    ]
    (root / "bundle.inventory").write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return len(files), total


def stage_bundle(
    args: argparse.Namespace,
    install_root: Path,
    wine: dict[str, object],
    box64: dict[str, object],
) -> None:
    partial = args.stage.with_name(args.stage.name + ".partial")
    if args.stage.exists() or partial.exists():
        raise RuntimeError("bundle stage or partial destination exists; refusing to overwrite")
    partial.mkdir(parents=True)
    try:
        (partial / "bin").mkdir()
        shutil.copy2(args.box64_stage / "box64", partial / "bin" / "box64")

        installed_arch = install_root / "x86_64"
        installed_wine = installed_arch / "lib" / "wine"
        copy_regular_tree(installed_wine / "x86_64-windows", partial / "wine/lib/wine/x86_64-windows")
        copy_regular_tree(installed_wine / "x86_64-unix", partial / "wine/lib/wine/x86_64-unix")
        copy_regular_tree(install_root / "share" / "wine", partial / "wine/share/wine")
        (partial / "wine/bin").mkdir(parents=True)
        shutil.copy2(installed_wine / "x86_64-unix" / "wine", partial / "wine/bin/wine64")
        shutil.copy2(installed_arch / "bin" / "wineserver", partial / "wine/bin/wineserver")

        (partial / "licenses").mkdir()
        (partial / "licenses/Wine-COPYING.LIB").write_bytes(
            git_blob(args.source, str(wine["revision"]), str(wine["license_files"][0])),
        )
        shutil.copy2(args.box64_stage / "LICENSE", partial / "licenses/Box64-LICENSE")

        strip = args.ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
        for path in sorted(item for item in partial.rglob("*") if item.is_file()):
            if is_elf(path):
                run(strip, "--strip-unneeded", path)
        for path in partial.rglob("*"):
            if path.is_file():
                relative = path.relative_to(partial).as_posix()
                path.chmod(0o755 if relative in EXECUTABLE_PATHS else 0o644)
            elif path.is_dir():
                path.chmod(0o755)

        payload_files = [path for path in partial.rglob("*") if path.is_file()]
        metadata = {
            "schemaVersion": 1,
            "bundleId": BUNDLE_ID,
            "hostAbi": "arm64-v8a",
            "guestArchitectures": ["x86_64"],
            "androidApi": ANDROID_API,
            "ndkRevision": EXPECTED_NDK,
            "wineVersion": wine["version"],
            "wineRevision": wine["revision"],
            "box64Version": box64["version"],
            "box64Revision": box64["revision"],
            "llvmMingwVersion": LLVM_MINGW_VERSION,
            "llvmVersion": LLVM_VERSION,
            "llvmMingwArchiveSha256": LLVM_MINGW_ARCHIVE_SHA256,
            "profile": "headless-bionic-x86_64",
            "sourcePatched": False,
            "sourceAdaptations": [
                "export exact Wine Git tree before configure",
                "define _GNU_SOURCE and pre-include strings.h for Android Bionic declarations",
                "compile PE files with pinned llvm-mingw instead of the NDK Clang PE frontend",
                "disable stale wineandroid.drv; graphics, audio, fonts and media integrations remain out of scope",
            ],
            "payloadFilesBeforeMetadata": len(payload_files),
            "payloadBytesBeforeMetadata": sum(path.stat().st_size for path in payload_files),
        }
        (partial / "build-manifest.json").write_text(
            json.dumps(metadata, indent=2, sort_keys=True) + "\n", encoding="utf-8", newline="\n",
        )
        (partial / "build-manifest.json").chmod(0o644)
        count, total = write_inventory(
            partial,
            {"wine": str(wine["revision"]), "box64": str(box64["revision"])},
        )
        args.stage.parent.mkdir(parents=True, exist_ok=True)
        partial.rename(args.stage)
        print(f"Staged {count} Wine/Box64 payload files ({total} bytes): {args.stage}")
    except BaseException:
        # Keep the partial tree for diagnosis; a subsequent run still refuses
        # to overwrite it, avoiding accidental mixing of two builds.
        raise


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/wine"))
    parser.add_argument(
        "--box64-stage", type=Path, default=Path("third_party/staged/box64/android/arm64-v8a"),
    )
    parser.add_argument(
        "--stage", type=Path, default=Path("third_party/staged/wine-box64/android/arm64-v8a"),
    )
    parser.add_argument("--work", type=Path, default=Path("/tmp/android-port-wine-build"))
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--llvm-mingw", type=Path, required=True)
    parser.add_argument("--llvm-mingw-archive", type=Path, required=True)
    parser.add_argument("--flex", type=Path, required=True)
    parser.add_argument("--jobs", type=int, default=max(1, os.cpu_count() or 1))
    parser.add_argument(
        "--from-install-root",
        type=Path,
        help="normalize a completed exact build after validating --target-build provenance",
    )
    parser.add_argument("--target-build", type=Path)
    args = parser.parse_args()
    if os.name != "posix":
        raise SystemExit("Wine Android builds must run inside Linux or WSL")
    if args.jobs < 1:
        raise SystemExit("--jobs must be positive")
    wine, box64 = validate_inputs(args)
    if args.from_install_root is not None:
        install_root = args.from_install_root.resolve()
        validate_reused_install(args, install_root)
    else:
        install_root = build_wine(args, str(wine["revision"]))
    stage_bundle(args, install_root, wine, box64)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (RuntimeError, subprocess.CalledProcessError) as error:
        print(f"Wine Android build failed: {error}", file=sys.stderr)
        raise SystemExit(1)
