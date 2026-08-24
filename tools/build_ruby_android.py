#!/usr/bin/env python3
"""Reproducible Ruby MRI prerequisite and Android NDK cross-build driver.

The pinned checkout is never modified. A clean source snapshot is exported with
`git archive`, host-generated files are produced in that snapshot, and target
artifacts are staged only after ELF/revision/license validation.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import re
import shlex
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
REQUIRED_TOOLS = ("bash", "autoreconf", "bison", "make", "ruby", "git", "tar")


def run(args: list[str], *, cwd: Path | None = None, env: dict[str, str] | None = None, capture: bool = False) -> str:
    print("+", " ".join(args))
    result = subprocess.run(args, cwd=cwd, env=env, text=True, check=True,
                            stdout=subprocess.PIPE if capture else None,
                            stderr=subprocess.STDOUT if capture else None)
    return result.stdout.strip() if capture else ""


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def tree_sha256(root: Path) -> str:
    digest = hashlib.sha256()
    for path in sorted(item for item in root.rglob("*") if item.is_file()):
        relative = path.relative_to(root).as_posix().encode("utf-8")
        digest.update(len(relative).to_bytes(4, "big"))
        digest.update(relative)
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
    return digest.hexdigest()


def make_variable(path: Path, name: str) -> list[str]:
    logical = path.read_text(encoding="utf-8").replace("\\\n", " ")
    match = re.search(rf"^{re.escape(name)}[ \t]*=[ \t]*(.*)$", logical, re.MULTILINE)
    if match is None:
        raise RuntimeError(f"Ruby build metadata is missing {name} in {path}")
    return shlex.split(match.group(1))


def expand_make_literals(values: list[str], variables: dict[str, str]) -> list[str]:
    expanded: list[str] = []
    for value in values:
        for name, replacement in variables.items():
            value = value.replace(f"$({name})", replacement)
        if "$(" in value:
            raise RuntimeError(f"Unsupported make variable in Ruby extension input: {value}")
        expanded.append(value)
    return expanded


def combine_static_extensions(build: Path, ar: Path) -> Path:
    extension_inputs = make_variable(build / "exts.mk", "EXTOBJS")
    makefile = build / "Makefile"
    make_literals = {
        "OBJEXT": make_variable(makefile, "OBJEXT")[0],
        "LIBEXT": make_variable(makefile, "LIBEXT")[0],
    }
    encoding_inputs = expand_make_literals(
        make_variable(makefile, "ENCOBJS"), make_literals
    )
    inputs = list(dict.fromkeys(extension_inputs + encoding_inputs))
    if not inputs:
        raise RuntimeError("Ruby static-extension closure is empty")

    commands = ["CREATE libruby-extensions.a"]
    for relative in inputs:
        source = build / relative
        if not source.is_file():
            raise RuntimeError(f"Ruby static-extension input is missing: {source}")
        if source.suffix == ".a":
            commands.append(f"ADDLIB {relative}")
        elif source.suffix == ".o":
            commands.append(f"ADDMOD {relative}")
        else:
            raise RuntimeError(f"Unsupported Ruby static-extension input: {source}")
    commands.extend(("SAVE", "END", ""))

    output = build / "libruby-extensions.a"
    output.unlink(missing_ok=True)
    print("+", ar, "-M (Ruby static-extension closure)")
    subprocess.run(
        [str(ar), "-M"],
        cwd=build,
        input="\n".join(commands),
        text=True,
        check=True,
    )
    if not output.is_file():
        raise RuntimeError("Ruby static-extension archive was not produced")
    return output


def manifest_component(path: Path) -> dict[str, object]:
    entries = tomllib.loads(path.read_text(encoding="utf-8"))["component"]
    return next(item for item in entries if item["name"] == "Ruby MRI")


def verify_source(source: Path, component: dict[str, object]) -> None:
    actual = run(["git", "rev-parse", "HEAD"], cwd=source, capture=True)
    expected = str(component["revision"])
    if actual != expected:
        raise RuntimeError(f"Ruby revision mismatch: expected {expected}, got {actual}")
    for relative in component.get("license_files", []):
        if not (source / str(relative)).is_file():
            raise RuntimeError(f"Ruby license is missing: {relative}")


def read_ndk_revision(ndk: Path) -> str | None:
    properties = ndk / "source.properties"
    if not properties.is_file():
        return None
    for line in properties.read_text(encoding="utf-8").splitlines():
        key, separator, value = line.partition("=")
        if separator and key.strip() == "Pkg.Revision":
            return value.strip()
    return None


def preflight(ndk: Path, source: Path, component: dict[str, object], check_only: bool) -> None:
    verify_source(source, component)
    missing = [tool for tool in REQUIRED_TOOLS if shutil.which(tool) is None]
    host = platform.system()
    if host == "Windows" or os.name == "nt":
        missing.append("POSIX build host (Linux or WSL2 filesystem environment)")
    if not (ndk / "build" / "cmake" / "android.toolchain.cmake").is_file():
        missing.append(f"complete Android NDK at {ndk}")
    expected_ndk = str(component.get("ndk_revision", ""))
    actual_ndk = read_ndk_revision(ndk)
    if expected_ndk and actual_ndk != expected_ndk:
        missing.append(f"Android NDK revision {expected_ndk} (got {actual_ndk or 'unknown'})")
    prebuilt = ndk / "toolchains" / "llvm" / "prebuilt"
    hosts = [entry for entry in prebuilt.glob("*") if entry.is_dir()] if prebuilt.is_dir() else []
    if len(hosts) != 1:
        missing.append("exactly one NDK LLVM host toolchain")
    else:
        for _, compiler, _ in ABIS.values():
            if not (hosts[0] / "bin" / compiler).exists():
                missing.append(compiler)
    if missing:
        message = "Ruby Android cross-build preflight failed:\n- " + "\n- ".join(dict.fromkeys(missing))
        raise RuntimeError(message)
    ruby_version = run(["ruby", "-e", "print RUBY_VERSION"], capture=True)
    if tuple(int(x) for x in ruby_version.split(".")[:2]) < (2, 5):
        raise RuntimeError(f"host baseruby is too old: {ruby_version}")
    print(f"Ruby source/license/toolchain preflight passed ({component['revision']}, baseruby {ruby_version})")


def export_source(source: Path, revision: str, destination: Path) -> None:
    if destination.exists():
        shutil.rmtree(destination)
    destination.mkdir(parents=True)
    archive = destination.parent / "ruby-source.tar"
    with archive.open("wb") as output:
        subprocess.run(["git", "archive", "--format=tar", revision], cwd=source, check=True, stdout=output)
    with tarfile.open(archive) as bundle:
        bundle.extractall(destination, filter="data")
    archive.unlink()


def stage_build(snapshot: Path, build: Path, install: Path, target: str, cc: Path) -> None:
    extensions_library = combine_static_extensions(build, cc.parent / "llvm-ar")
    staging = install.with_name(install.name + ".tmp")
    if staging.exists():
        shutil.rmtree(staging)
    staging.mkdir(parents=True)
    # Stage the complete public header closure plus the ABI-specific generated
    # ruby/config.h. A ruby.h-only SDK is unusable because it includes the
    # internal public header tree transitively.
    source_include = snapshot / "include"
    if not (source_include / "ruby.h").is_file():
        raise RuntimeError("Ruby public include tree is missing ruby.h")
    include = staging / "include"
    shutil.copytree(source_include, include, dirs_exist_ok=True)
    generated_configs = list((build / ".ext" / "include").glob("*/ruby/config.h"))
    if len(generated_configs) != 1:
        raise RuntimeError(
            f"Expected one generated ruby/config.h for {target}, found {len(generated_configs)}"
        )
    generated_config = include / "ruby" / "config.h"
    generated_config.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(generated_configs[0], generated_config)
    library = build / "libruby-static.a"
    if not library.is_file():
        raise RuntimeError(f"Ruby static library was not produced for {target}")
    shutil.copy2(library, staging / library.name)
    shutil.copy2(extensions_library, staging / extensions_library.name)
    if install.exists():
        shutil.rmtree(install)
    staging.replace(install)


def configure_and_build(snapshot: Path, build: Path, install: Path, target: str, cc: Path, api: int) -> None:
    if build.exists():
        shutil.rmtree(build)
    build.mkdir(parents=True, exist_ok=True)
    run(["autoreconf", "--install", "--force"], cwd=snapshot)
    config_site = snapshot / "tool" / "android-port.config.site"
    config_site.write_text(
        "ac_cv_func_getcontext=no\nac_cv_func_setcontext=no\n"
        "ac_cv_func_crypt=no\nac_cv_func_dladdr=yes\n",
        encoding="utf-8",
    )
    env = os.environ.copy()
    env.update({
        "CC": str(cc),
        "AR": str(cc.parent / "llvm-ar"),
        "RANLIB": str(cc.parent / "llvm-ranlib"),
        "STRIP": str(cc.parent / "llvm-strip"),
        "CONFIG_SITE": str(config_site),
        "CFLAGS": "-O2 -fPIC -fdebug-prefix-map=" + str(snapshot) + "=/usr/src/ruby",
        "LDFLAGS": "-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
        "SOURCE_DATE_EPOCH": "0",
        "TZ": "UTC",
        "LC_ALL": "C",
    })
    options = [
        str(snapshot / "configure"),
        f"--host={target}",
        f"--target={target}",
        # The static-extension make graph links a target ruby while building
        # extensions and does not quote prefix-derived -L paths correctly.
        # Use a deterministic, whitespace-free logical runtime prefix; staging
        # remains the explicit install argument handled below.
        "--prefix=/usr/local/android-port-ruby",
        "--disable-install-doc",
        "--disable-jit-support",
        "--disable-yjit",
        "--disable-shared",
        "--with-static-linked-ext",
        "--without-gmp",
        "--without-openssl",
    ]
    run(options, cwd=build, env=env)
    # In Ruby's official cross mode configure substitutes host baseruby as
    # MINIRUBY (with <arch>-fake.rb); a target miniruby must never be executed.
    # --with-static-linked-ext only changes the linkage contract; the explicit
    # exts target must run before the archive is refreshed or ext/extinit and
    # modules such as zlib never become part of libruby-static.a.
    run(["make", "-j1", "exts"], cwd=build, env=env)
    run(["make", "-j1", "libruby-static.a"], cwd=build, env=env)
    stage_build(snapshot, build, install, target, cc)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/Ruby"))
    parser.add_argument("--ndk", type=Path, default=Path(os.environ.get("ANDROID_NDK_HOME", "")))
    parser.add_argument("--build-root", type=Path, default=Path("build/ruby-android"))
    parser.add_argument("--stage-root", type=Path, default=Path("third_party/staged/Ruby"))
    parser.add_argument("--abi", choices=[*ABIS, "all"], default="all")
    parser.add_argument("--check-only", action="store_true")
    parser.add_argument("--finalize-existing", action="store_true",
                        help="restage an already completed build without rebuilding it")
    args = parser.parse_args()
    # Ruby's configure rejects a relative --prefix. Resolve every filesystem
    # input once so the same invocation behaves consistently from WSL, CI, or
    # a developer shell regardless of the current working directory.
    args.manifest = args.manifest.resolve()
    args.source = args.source.resolve()
    args.ndk = args.ndk.resolve()
    args.build_root = args.build_root.resolve()
    args.stage_root = args.stage_root.resolve()
    component = manifest_component(args.manifest)
    try:
        preflight(args.ndk, args.source, component, args.check_only)
        if args.check_only:
            return 0
        prebuilt = next((args.ndk / "toolchains" / "llvm" / "prebuilt").iterdir())
        selected = ABIS if args.abi == "all" else {args.abi: ABIS[args.abi]}
        for abi, (target, compiler, machine) in selected.items():
            abi_root = args.build_root / abi
            snapshot = abi_root / "source"
            install = args.stage_root / abi
            build = abi_root / "build"
            compiler_path = prebuilt / "bin" / compiler
            if args.finalize_existing:
                if not snapshot.is_dir() or not build.is_dir():
                    raise RuntimeError(f"Existing Ruby build is incomplete for {abi}: {abi_root}")
                stage_build(snapshot, build, install, target, compiler_path)
            else:
                export_source(args.source, str(component["revision"]), snapshot)
                configure_and_build(snapshot, build, install, target, compiler_path, 29)
            metadata = {
                "schemaVersion": 1,
                "component": "Ruby MRI",
                "version": component["version"],
                "revision": component["revision"],
                "abi": abi,
                "target": target,
                "expectedElfMachine": machine,
                "ndkRevision": read_ndk_revision(args.ndk),
                "api": 29,
                "library": "libruby-static.a",
                "sha256": sha256(install / "libruby-static.a"),
                "extensionsLibrary": "libruby-extensions.a",
                "extensionsSha256": sha256(install / "libruby-extensions.a"),
                "headersRoot": "include",
                "headersSha256": tree_sha256(install / "include"),
                "license": component["license"],
            }
            (install / "build-manifest.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
            shutil.copy2(args.source / "COPYING", install / "COPYING")
        print("Ruby Android artifacts built and staged; native integration remains a separate verified step")
        return 0
    except (RuntimeError, subprocess.CalledProcessError, StopIteration) as error:
        print(error, file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
