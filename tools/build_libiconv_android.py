#!/usr/bin/env python3
"""Reproducibly cross-build pinned GNU libiconv/libcharset for Android."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import tarfile
import tomllib
from pathlib import Path

ABIS = {
    "arm64-v8a": ("aarch64-linux-android", "aarch64-linux-android29-clang", "AArch64"),
    "x86_64": ("x86_64-linux-android", "x86_64-linux-android29-clang", "Advanced Micro Devices X86-64"),
}
REQUIRED_TOOLS = (
    "bash", "autoconf", "automake", "aclocal", "gperf", "groff", "make", "git", "tar"
)
EXPECTED_NDK_REVISION = "28.2.13676358"


def run(args: list[str], *, cwd: Path | None = None,
        env: dict[str, str] | None = None, capture: bool = False) -> str:
    print("+", " ".join(args))
    result = subprocess.run(
        args,
        cwd=cwd,
        env=env,
        text=True,
        check=True,
        stdout=subprocess.PIPE if capture else None,
        stderr=subprocess.STDOUT if capture else None,
    )
    return result.stdout.strip() if capture else ""


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def tree_digest(root: Path) -> str:
    value = hashlib.sha256()
    for path in sorted(item for item in root.rglob("*") if item.is_file()):
        relative = path.relative_to(root).as_posix().encode("utf-8")
        value.update(len(relative).to_bytes(4, "big"))
        value.update(relative)
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                value.update(chunk)
    return value.hexdigest()


def component_from(path: Path) -> dict[str, object]:
    entries = tomllib.loads(path.read_text(encoding="utf-8"))["component"]
    return next(item for item in entries if item["name"] == "GNU libiconv")


def ndk_revision(ndk: Path) -> str | None:
    properties = ndk / "source.properties"
    if not properties.is_file():
        return None
    for line in properties.read_text(encoding="utf-8").splitlines():
        key, separator, value = line.partition("=")
        if separator and key.strip() == "Pkg.Revision":
            return value.strip()
    return None


def preflight(ndk: Path, source: Path, gnulib: Path,
              component: dict[str, object], gnulib_component: dict[str, object]) -> None:
    actual = run(["git", "rev-parse", "HEAD"], cwd=source, capture=True)
    if actual != component["revision"]:
        raise RuntimeError(f"libiconv revision mismatch: expected {component['revision']}, got {actual}")
    if not (source / "COPYING.LIB").is_file():
        raise RuntimeError("GNU libiconv COPYING.LIB is missing")
    gnulib_actual = run(["git", "rev-parse", "HEAD"], cwd=gnulib, capture=True)
    if gnulib_actual != gnulib_component["revision"]:
        raise RuntimeError(
            f"gnulib revision mismatch: expected {gnulib_component['revision']}, got {gnulib_actual}"
        )
    if not (gnulib / "COPYING").is_file():
        raise RuntimeError("GNU gnulib COPYING is missing")
    missing = [tool for tool in REQUIRED_TOOLS if shutil.which(tool) is None]
    if platform.system() == "Windows" or os.name == "nt":
        missing.append("POSIX build host (Linux or WSL2 filesystem environment)")
    if ndk_revision(ndk) != EXPECTED_NDK_REVISION:
        missing.append(f"Android NDK revision {EXPECTED_NDK_REVISION}")
    prebuilt_root = ndk / "toolchains" / "llvm" / "prebuilt"
    hosts = [entry for entry in prebuilt_root.glob("*") if entry.is_dir()] if prebuilt_root.is_dir() else []
    if len(hosts) != 1:
        missing.append("exactly one NDK LLVM host toolchain")
    else:
        for _, compiler, _ in ABIS.values():
            if not (hosts[0] / "bin" / compiler).is_file():
                missing.append(compiler)
    if missing:
        raise RuntimeError("libiconv Android preflight failed:\n- " + "\n- ".join(dict.fromkeys(missing)))
    print(f"GNU libiconv source/license/toolchain preflight passed ({component['revision']})")


def export_source(source: Path, revision: str, destination: Path) -> None:
    if destination.exists():
        shutil.rmtree(destination)
    destination.mkdir(parents=True)
    archive = destination.parent / "libiconv-source.tar"
    with archive.open("wb") as output:
        subprocess.run(["git", "archive", "--format=tar", revision], cwd=source,
                       check=True, stdout=output)
    with tarfile.open(archive) as bundle:
        bundle.extractall(destination, filter="data")
    archive.unlink()


def build_abi(snapshot: Path, gnulib_snapshot: Path, build: Path, stage: Path,
              target: str, cc: Path) -> None:
    if build.exists():
        shutil.rmtree(build)
    if stage.exists():
        shutil.rmtree(stage)
    build.mkdir(parents=True)
    stage.mkdir(parents=True)

    host_env = os.environ.copy()
    host_env.update({
        "GNULIB_SRCDIR": str(gnulib_snapshot),
        "CC": shutil.which("cc") or shutil.which("gcc") or "cc",
        "CFLAGS": "-O2",
        "LC_ALL": "C",
    })
    run(["bash", "autogen.sh"], cwd=snapshot, env=host_env)

    env = os.environ.copy()
    env.update({
        "CC": str(cc),
        "AR": str(cc.parent / "llvm-ar"),
        "RANLIB": str(cc.parent / "llvm-ranlib"),
        "STRIP": str(cc.parent / "llvm-strip"),
        "CFLAGS": f"-O2 -fPIC -fdebug-prefix-map={snapshot}=/usr/src/libiconv",
        "LDFLAGS": "-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
        "SOURCE_DATE_EPOCH": "0",
        "TZ": "UTC",
        "LC_ALL": "C",
        "GNULIB_SRCDIR": str(gnulib_snapshot),
    })
    run([
        str(snapshot / "configure"),
        f"--host={target}",
        f"--prefix={stage}",
        "--disable-shared",
        "--enable-static",
        "--disable-nls",
        "--disable-rpath",
        "--disable-relocatable",
    ], cwd=build, env=env)
    run(["make", "-j1"], cwd=build, env=env)

    outputs = {
        "libiconv.a": build / "lib" / ".libs" / "libiconv.a",
        "libcharset.a": build / "libcharset" / "lib" / ".libs" / "libcharset.a",
    }
    for name, source in outputs.items():
        if not source.is_file():
            raise RuntimeError(f"GNU libiconv build did not produce {source}")
        shutil.copy2(source, stage / name)

    include = stage / "include"
    include.mkdir()
    headers = {
        "iconv.h": build / "include" / "iconv.h",
        "libcharset.h": build / "libcharset" / "include" / "libcharset.h",
        "localcharset.h": build / "libcharset" / "include" / "localcharset.h",
    }
    for name, source in headers.items():
        if not source.is_file():
            raise RuntimeError(f"GNU libiconv generated header is missing: {source}")
        shutil.copy2(source, include / name)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/libiconv"))
    parser.add_argument("--gnulib-source", type=Path, default=Path("third_party/src/gnulib"))
    parser.add_argument("--ndk", type=Path, default=Path(os.environ.get("ANDROID_NDK_HOME", "")))
    parser.add_argument("--build-root", type=Path, default=Path("build/libiconv-android"))
    parser.add_argument("--stage-root", type=Path, default=Path("third_party/staged/libiconv"))
    parser.add_argument("--abi", choices=[*ABIS, "all"], default="all")
    parser.add_argument("--check-only", action="store_true")
    args = parser.parse_args()
    args.manifest = args.manifest.resolve()
    args.source = args.source.resolve()
    args.gnulib_source = args.gnulib_source.resolve()
    args.ndk = args.ndk.resolve()
    args.build_root = args.build_root.resolve()
    args.stage_root = args.stage_root.resolve()
    component = component_from(args.manifest)
    components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
    gnulib_component = next(item for item in components if item["name"] == "GNU gnulib")
    try:
        preflight(args.ndk, args.source, args.gnulib_source, component, gnulib_component)
        if args.check_only:
            return 0
        prebuilt = next((args.ndk / "toolchains" / "llvm" / "prebuilt").iterdir())
        selected = ABIS if args.abi == "all" else {args.abi: ABIS[args.abi]}
        for abi, (target, compiler, machine) in selected.items():
            abi_root = args.build_root / abi
            snapshot = abi_root / "source"
            gnulib_snapshot = abi_root / "gnulib"
            stage = args.stage_root / abi
            export_source(args.source, str(component["revision"]), snapshot)
            export_source(args.gnulib_source, str(gnulib_component["revision"]), gnulib_snapshot)
            build_abi(snapshot, gnulib_snapshot, abi_root / "build", stage,
                      target, prebuilt / "bin" / compiler)
            metadata = {
                "schemaVersion": 1,
                "component": "GNU libiconv",
                "version": component["version"],
                "revision": component["revision"],
                "gnulibRevision": gnulib_component["revision"],
                "abi": abi,
                "target": target,
                "expectedElfMachine": machine,
                "ndkRevision": ndk_revision(args.ndk),
                "api": 29,
                "libraries": {
                    name: digest(stage / name) for name in ("libiconv.a", "libcharset.a")
                },
                "headersRoot": "include",
                "headers": {
                    name: digest(stage / "include" / name)
                    for name in ("iconv.h", "libcharset.h", "localcharset.h")
                },
                "headersSha256": tree_digest(stage / "include"),
                "license": component["license"],
            }
            (stage / "build-manifest.json").write_text(
                json.dumps(metadata, indent=2) + "\n", encoding="utf-8"
            )
            shutil.copy2(args.source / "COPYING.LIB", stage / "COPYING.LIB")
        print("GNU libiconv Android artifacts built and staged")
        return 0
    except (RuntimeError, subprocess.CalledProcessError, StopIteration) as error:
        print(error, file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
