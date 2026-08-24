#!/usr/bin/env python3
"""Acquire a declared MKXP source component at its immutable revision.

The checkout is refused if the destination exists, the component is not marked
for source acquisition, or the checked-out revision/license does not match the
manifest. No binaries are downloaded.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import stat
import subprocess
import sys
import tomllib
from pathlib import Path


def run(*args: str, cwd: Path | None = None) -> str:
    return subprocess.check_output(args, cwd=cwd, text=True, stderr=subprocess.STDOUT).strip()


def remove_checkout(path: Path) -> None:
    """Remove an incomplete Git checkout, including read-only Windows pack files."""

    def make_writable_and_retry(function, item: str, _error_info) -> None:
        os.chmod(item, os.stat(item).st_mode | stat.S_IWRITE)
        function(item)

    shutil.rmtree(path, onerror=make_writable_and_retry)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("name")
    parser.add_argument("destination", type=Path)
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    args = parser.parse_args()
    components = tomllib.loads(args.manifest.read_text(encoding="utf-8")).get("component", [])
    component = next((item for item in components if item.get("name") == args.name), None)
    if component is None or not component.get("pin_required", False):
        raise SystemExit("component is not declared as a pinned source component")
    if component.get("integration_status") not in {"selected-not-acquired", "source-acquired"}:
        raise SystemExit("component status does not permit source acquisition")
    if args.destination.exists():
        raise SystemExit("destination already exists; refusing to overwrite user files")

    temporary = args.destination.with_name(args.destination.name + ".partial")
    if temporary.exists():
        raise SystemExit("partial destination already exists; inspect and remove it manually")
    try:
        run("git", "clone", "--filter=blob:none", "--no-checkout", component["source"], str(temporary))
        run("git", "checkout", "--detach", component["revision"], cwd=temporary)
        actual = run("git", "rev-parse", "HEAD", cwd=temporary)
        if actual != component["revision"]:
            raise RuntimeError(f"revision mismatch: expected {component['revision']}, got {actual}")
        license_files = component.get("license_files", [])
        if not license_files or any(not (temporary / item).is_file() for item in license_files):
            raise RuntimeError("declared upstream license file is absent")
        digest = hashlib.sha256((temporary / license_files[0]).read_bytes()).hexdigest()
        print(f"verified revision={actual} license_sha256={digest}")
        temporary.rename(args.destination)
    except Exception:
        if temporary.exists():
            remove_checkout(temporary)
        raise
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except subprocess.CalledProcessError as error:
        print(error.output, file=sys.stderr)
        raise SystemExit(error.returncode)
