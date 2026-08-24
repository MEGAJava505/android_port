#!/usr/bin/env python3
"""Verify staged Ruby MRI Android static archives before native integration."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import tomllib
from pathlib import Path

EXPECTED = {"arm64-v8a": "AArch64", "x86_64": "Advanced Micro Devices X86-64"}
REQUIRED_CORE_SYMBOLS = ("ruby_init", "ruby_options", "ruby_cleanup")
REQUIRED_EXTENSION_SYMBOLS = ("Init_ext", "Init_zlib", "Init_objspace", "Init_encdb", "Init_transdb")
EXPECTED_NDK_REVISION = "28.2.13676358"


def run(*args: str, cwd: Path | None = None) -> str:
    return subprocess.check_output(args, cwd=cwd, text=True, stderr=subprocess.STDOUT)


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


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source", type=Path, default=Path("third_party/src/Ruby"))
    parser.add_argument("--stage-root", type=Path, default=Path("third_party/staged/Ruby"))
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--nm", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    args = parser.parse_args()
    components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
    ruby = next(item for item in components if item["name"] == "Ruby MRI")
    errors: list[str] = []
    properties = args.ndk / "source.properties"
    actual_ndk = None
    if properties.is_file():
        for line in properties.read_text(encoding="utf-8").splitlines():
            key, separator, value = line.partition("=")
            if separator and key.strip() == "Pkg.Revision":
                actual_ndk = value.strip()
                break
    if actual_ndk != EXPECTED_NDK_REVISION:
        errors.append(f"NDK revision mismatch: expected {EXPECTED_NDK_REVISION}, got {actual_ndk or 'unknown'}")
    actual = run("git", "rev-parse", "HEAD", cwd=args.source).strip()
    if actual != ruby["revision"]:
        errors.append(f"source revision mismatch: {actual}")
    if not (args.source / "COPYING").is_file():
        errors.append("source license COPYING is missing")
    for abi, machine in EXPECTED.items():
        root = args.stage_root / abi
        library = root / "libruby-static.a"
        extensions_library = root / "libruby-extensions.a"
        metadata_path = root / "build-manifest.json"
        include = root / "include"
        if (not library.is_file() or not extensions_library.is_file()
                or not metadata_path.is_file() or not (root / "COPYING").is_file()
                or not (include / "ruby.h").is_file() or not (include / "ruby" / "config.h").is_file()):
            errors.append(f"{abi}: staged library, public headers, metadata, or license missing")
            continue
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        if (metadata.get("revision") != ruby["revision"] or metadata.get("abi") != abi
                or metadata.get("ndkRevision") != EXPECTED_NDK_REVISION):
            errors.append(f"{abi}: build metadata provenance mismatch")
        if metadata.get("sha256") != digest(library):
            errors.append(f"{abi}: core archive digest mismatch")
        if (metadata.get("extensionsLibrary") != "libruby-extensions.a"
                or metadata.get("extensionsSha256") != digest(extensions_library)):
            errors.append(f"{abi}: static-extension archive contract mismatch")
        if metadata.get("headersRoot") != "include" or metadata.get("headersSha256") != tree_digest(include):
            errors.append(f"{abi}: public header tree digest mismatch")
        for archive, required_symbols in (
            (library, REQUIRED_CORE_SYMBOLS),
            (extensions_library, REQUIRED_EXTENSION_SYMBOLS),
        ):
            headers = run(str(args.readelf), "-hW", str(archive))
            machines = set(re.findall(r"Machine:\s+([^\r\n]+)", headers))
            if machines != {machine}:
                errors.append(f"{abi}: {archive.name} object machines are {sorted(machines)}")
            symbols = run(str(args.nm), "-g", "--defined-only", str(archive))
            for symbol in required_symbols:
                if re.search(rf"\b{re.escape(symbol)}$", symbols, re.MULTILINE) is None:
                    errors.append(f"{abi}: {archive.name} missing symbol {symbol}")
    if errors:
        print("Ruby Android verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Verified Ruby revision/license, core/extensions digests, target ABI and runtime symbols")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
