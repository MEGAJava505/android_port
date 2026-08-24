#!/usr/bin/env python3
"""Validate pinned third-party provenance without downloading or executing sources."""

from __future__ import annotations

import argparse
import re
import sys
import tomllib
from pathlib import Path
from urllib.parse import urlparse

SHA1 = re.compile(r"^[0-9a-f]{40}$")
REQUIRED = {"name", "version", "source", "license", "modifications", "build_scripts", "notices"}
PINNED_REQUIRED = {"revision", "integration_status"}


def validate(manifest: Path) -> list[str]:
    errors: list[str] = []
    data = tomllib.loads(manifest.read_text(encoding="utf-8"))
    components = data.get("component", [])
    names: set[str] = set()
    for index, component in enumerate(components, 1):
        label = component.get("name", f"component #{index}")
        missing = sorted(REQUIRED - component.keys())
        if missing:
            errors.append(f"{label}: missing fields: {', '.join(missing)}")
        if label.casefold() in names:
            errors.append(f"{label}: duplicate component name")
        names.add(label.casefold())
        source = component.get("source", "")
        parsed = urlparse(source)
        if parsed.scheme != "https" or not parsed.netloc:
            errors.append(f"{label}: source must be an HTTPS URL")
        if component.get("pin_required", False):
            missing_pin = sorted(PINNED_REQUIRED - component.keys())
            if missing_pin:
                errors.append(f"{label}: missing pinned fields: {', '.join(missing_pin)}")
            revision = component.get("revision", "")
            if not SHA1.fullmatch(revision):
                errors.append(f"{label}: revision must be an immutable 40-character lowercase Git SHA")
            if component.get("integration_status") not in {"selected-not-acquired", "source-acquired", "integrated"}:
                errors.append(f"{label}: invalid integration_status")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest", nargs="?", default="third_party/components.toml", type=Path)
    args = parser.parse_args()
    errors = validate(args.manifest)
    if errors:
        print("Third-party provenance validation failed:", file=sys.stderr)
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1
    print(f"Validated third-party provenance: {args.manifest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
