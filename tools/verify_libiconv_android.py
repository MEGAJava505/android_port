#!/usr/bin/env python3
"""Verify staged GNU libiconv/libcharset archives before CMake consumes them."""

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
EXPECTED_NDK_REVISION = "28.2.13676358"
SYMBOLS = {
    "libiconv.a": ("libiconv_open", "libiconv", "libiconv_close"),
    "libcharset.a": ("locale_charset",),
}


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
    parser.add_argument("--source", type=Path, default=Path("third_party/src/libiconv"))
    parser.add_argument("--stage-root", type=Path, default=Path("third_party/staged/libiconv"))
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--nm", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    args = parser.parse_args()
    components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
    component = next(item for item in components if item["name"] == "GNU libiconv")
    errors: list[str] = []
    actual = run("git", "rev-parse", "HEAD", cwd=args.source).strip()
    if actual != component["revision"]:
        errors.append(f"source revision mismatch: {actual}")
    if not (args.source / "COPYING.LIB").is_file():
        errors.append("source license COPYING.LIB is missing")
    properties = args.ndk / "source.properties"
    if EXPECTED_NDK_REVISION not in properties.read_text(encoding="utf-8"):
        errors.append("NDK revision mismatch")
    for abi, machine in EXPECTED.items():
        root = args.stage_root / abi
        metadata_path = root / "build-manifest.json"
        include = root / "include"
        required = [metadata_path, root / "COPYING.LIB", include / "iconv.h",
                    include / "libcharset.h", include / "localcharset.h"]
        required.extend(root / name for name in SYMBOLS)
        if not all(path.is_file() for path in required):
            errors.append(f"{abi}: staged libraries, headers, metadata, or license missing")
            continue
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        if (metadata.get("revision") != component["revision"] or metadata.get("abi") != abi
                or metadata.get("ndkRevision") != EXPECTED_NDK_REVISION or metadata.get("api") != 29):
            errors.append(f"{abi}: build metadata provenance mismatch")
        if metadata.get("headersSha256") != tree_digest(include):
            errors.append(f"{abi}: public header tree digest mismatch")
        for header_name in ("iconv.h", "libcharset.h", "localcharset.h"):
            if metadata.get("headers", {}).get(header_name) != digest(include / header_name):
                errors.append(f"{abi}: {header_name} digest mismatch")
        for library_name, symbols in SYMBOLS.items():
            library = root / library_name
            if metadata.get("libraries", {}).get(library_name) != digest(library):
                errors.append(f"{abi}: {library_name} digest mismatch")
            headers = run(str(args.readelf), "-hW", str(library))
            machines = set(re.findall(r"Machine:\s+([^\r\n]+)", headers))
            if machines != {machine}:
                errors.append(f"{abi}: {library_name} object machines are {sorted(machines)}")
            defined = run(str(args.nm), "-g", "--defined-only", str(library))
            for symbol in symbols:
                if re.search(rf"\b{re.escape(symbol)}$", defined, re.MULTILINE) is None:
                    errors.append(f"{abi}: {library_name} missing symbol {symbol}")
    if errors:
        print("GNU libiconv Android verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Verified GNU libiconv revision/license, digests, target ABI and required symbols")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
