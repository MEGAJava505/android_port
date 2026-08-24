#!/usr/bin/env python3
"""Create the deterministic inner artifact consumed by WineBundleArchiveInstaller."""

from __future__ import annotations

import argparse
import hashlib
import os
import re
import shutil
import sys
import zipfile
from pathlib import Path

BUNDLE_MAGIC = "android-port-wine-bundle-v1"
INVENTORY_NAME = "bundle.inventory"
SAFE_PATH = re.compile(r"^[A-Za-z0-9._+/-]+$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
FIXED_ZIP_TIME = (1980, 1, 1, 0, 0, 0)
MAX_FILES = 2048
MAX_FILE_BYTES = 512 * 1024 * 1024
MAX_TOTAL_BYTES = 4 * 1024 * 1024 * 1024


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def stream_digest(stream) -> str:
    value = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        value.update(chunk)
    return value.hexdigest()


def parse_inventory(contents: str) -> list[tuple[str, str, str]]:
    lines = contents.splitlines()
    if len(lines) < 2 or lines[0] != BUNDLE_MAGIC:
        raise ValueError("invalid Wine bundle inventory magic")
    files: list[tuple[str, str, str]] = []
    paths: set[str] = set()
    casefolded: set[str] = set()
    for line in lines[1:]:
        if not line.startswith("file="):
            continue
        fields = line.removeprefix("file=").split("\t")
        if len(fields) != 3 or not SHA256.fullmatch(fields[0]) or fields[1] not in {"r", "x"}:
            raise ValueError("invalid Wine bundle file entry")
        relative = fields[2]
        if (
            len(relative) not in range(1, 241)
            or not SAFE_PATH.fullmatch(relative)
            or any(part in {"", ".", ".."} for part in relative.split("/"))
            or relative in paths
            or relative.casefold() in casefolded
        ):
            raise ValueError(f"unsafe, duplicate, or case-colliding bundle path: {relative}")
        paths.add(relative)
        casefolded.add(relative.casefold())
        files.append((relative, fields[0], fields[1]))
    if not files or len(files) > MAX_FILES:
        raise ValueError("Wine bundle inventory has an invalid file count")
    return files


def verify_stage(stage: Path) -> tuple[bytes, list[tuple[str, str, str]], int]:
    root = stage.resolve()
    inventory_path = root / INVENTORY_NAME
    if not inventory_path.is_file() or inventory_path.is_symlink():
        raise ValueError("bundle.inventory is missing or unsafe")
    inventory = inventory_path.read_bytes()
    if len(inventory) > 1024 * 1024:
        raise ValueError("bundle.inventory exceeds the bounded size")
    files = parse_inventory(inventory.decode("utf-8"))

    actual: set[str] = set()
    for path in root.rglob("*"):
        relative = path.relative_to(root).as_posix()
        if path.is_symlink():
            raise ValueError(f"symlink rejected: {relative}")
        if path.is_file() and relative != INVENTORY_NAME:
            actual.add(relative)
    declared = {relative for relative, _, _ in files}
    if actual != declared:
        missing = sorted(declared - actual)
        extra = sorted(actual - declared)
        raise ValueError(f"bundle tree mismatch: missing={missing[:1]} extra={extra[:1]}")

    total = 0
    for relative, expected, _ in files:
        path = root / relative
        size = path.stat().st_size
        if size > MAX_FILE_BYTES:
            raise ValueError(f"bundle file exceeds the bounded size: {relative}")
        total += size
        if total > MAX_TOTAL_BYTES:
            raise ValueError("bundle exceeds the bounded total size")
        if digest(path) != expected:
            raise ValueError(f"bundle digest mismatch: {relative}")
    return inventory, files, total


def zip_info(name: str, executable: bool = False) -> zipfile.ZipInfo:
    info = zipfile.ZipInfo(name, FIXED_ZIP_TIME)
    info.create_system = 3
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = ((0o100755 if executable else 0o100644) & 0xFFFF) << 16
    return info


def package_bundle(stage: Path, destination: Path) -> tuple[int, int, str]:
    root = stage.resolve()
    output = destination.resolve()
    partial = output.with_name(output.name + ".partial")
    if output.exists() or partial.exists():
        raise ValueError(f"destination or partial file exists; refusing to overwrite: {output}")
    inventory, files, total = verify_stage(root)
    output.parent.mkdir(parents=True, exist_ok=True)
    try:
        with zipfile.ZipFile(
            partial,
            mode="x",
            compression=zipfile.ZIP_DEFLATED,
            compresslevel=6,
            allowZip64=True,
        ) as archive:
            archive.writestr(zip_info(INVENTORY_NAME), inventory, compress_type=zipfile.ZIP_DEFLATED)
            for relative, _, mode in files:
                with (root / relative).open("rb") as source:
                    with archive.open(zip_info(relative, executable=mode == "x"), mode="w") as target:
                        shutil.copyfileobj(source, target, length=1024 * 1024)
        os.replace(partial, output)
    except BaseException:
        partial.unlink(missing_ok=True)
        raise
    verify_archive(output)
    return len(files), total, digest(output)


def verify_archive(archive_path: Path) -> tuple[int, int]:
    with zipfile.ZipFile(archive_path, "r") as archive:
        entries = archive.infolist()
        if not entries or entries[0].filename != INVENTORY_NAME or entries[0].is_dir():
            raise ValueError("bundle.inventory is not the first regular archive entry")
        if any(entry.is_dir() or entry.compress_type not in {zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED} for entry in entries):
            raise ValueError("archive contains an unsupported entry")
        inventory = archive.read(entries[0]).decode("utf-8")
        files = parse_inventory(inventory)
        expected_names = [INVENTORY_NAME, *(relative for relative, _, _ in files)]
        if [entry.filename for entry in entries] != expected_names:
            raise ValueError("archive entries do not exactly match inventory order")
        total = 0
        for entry, (relative, expected, _) in zip(entries[1:], files, strict=True):
            if entry.file_size > MAX_FILE_BYTES:
                raise ValueError(f"archive entry exceeds the bounded size: {relative}")
            total += entry.file_size
            if total > MAX_TOTAL_BYTES:
                raise ValueError("archive exceeds the bounded total size")
            with archive.open(entry, "r") as stream:
                if stream_digest(stream) != expected:
                    raise ValueError(f"archive digest mismatch: {relative}")
    return len(files), total


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--stage",
        type=Path,
        default=Path("third_party/staged/wine-box64/android/arm64-v8a"),
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("third_party/staged/wine-box64/android/wine-box64-arm64-baseline-1.bundle.zip"),
    )
    parser.add_argument("--verify-only", type=Path)
    args = parser.parse_args()
    try:
        if args.verify_only is not None:
            count, total = verify_archive(args.verify_only)
            print(f"Verified Wine bundle archive: {count} files, {total} payload bytes")
        else:
            count, total, archive_sha256 = package_bundle(args.stage, args.output)
            print(
                f"Packaged Wine bundle archive: {count} files, {total} payload bytes, "
                f"sha256={archive_sha256}: {args.output}",
            )
        return 0
    except (OSError, UnicodeError, ValueError, zipfile.BadZipFile) as error:
        print(f"Wine bundle packaging failed: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
