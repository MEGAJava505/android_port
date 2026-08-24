from __future__ import annotations

import hashlib
import importlib.util
import tempfile
import unittest
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location(
    "package_wine_bundle",
    ROOT / "tools" / "package_wine_bundle.py",
)
assert SPEC is not None and SPEC.loader is not None
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class PackageWineBundleTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)

    def test_package_is_deterministic_and_round_trips(self) -> None:
        stage = self.create_stage()
        first = self.root / "first.bundle.zip"
        second = self.root / "second.bundle.zip"

        first_result = MODULE.package_bundle(stage, first)
        second_result = MODULE.package_bundle(stage, second)

        self.assertEqual(first_result, second_result)
        self.assertEqual(first.read_bytes(), second.read_bytes())
        self.assertEqual((3, 21), MODULE.verify_archive(first))
        with zipfile.ZipFile(first) as archive:
            self.assertEqual("bundle.inventory", archive.infolist()[0].filename)
            self.assertEqual(
                [
                    "bundle.inventory",
                    "bin/box64",
                    "wine/bin/wine64",
                    "wine/bin/wineserver",
                ],
                archive.namelist(),
            )

    def test_tampered_stage_is_rejected_before_output_creation(self) -> None:
        stage = self.create_stage()
        (stage / "bin/box64").write_bytes(b"tampered")
        output = self.root / "tampered.bundle.zip"

        with self.assertRaisesRegex(ValueError, "digest mismatch"):
            MODULE.package_bundle(stage, output)

        self.assertFalse(output.exists())
        self.assertFalse(output.with_name(output.name + ".partial").exists())

    def test_unlisted_stage_file_is_rejected(self) -> None:
        stage = self.create_stage()
        (stage / "extra.bin").write_bytes(b"extra")

        with self.assertRaisesRegex(ValueError, "tree mismatch"):
            MODULE.package_bundle(stage, self.root / "extra.bundle.zip")

    def test_existing_destination_is_never_overwritten(self) -> None:
        stage = self.create_stage()
        output = self.root / "existing.bundle.zip"
        output.write_bytes(b"keep")

        with self.assertRaisesRegex(ValueError, "refusing to overwrite"):
            MODULE.package_bundle(stage, output)

        self.assertEqual(b"keep", output.read_bytes())

    def create_stage(self) -> Path:
        stage = self.root / "stage"
        payloads = {
            "bin/box64": b"box64-a",
            "wine/bin/wine64": b"wine64-a",
            "wine/bin/wineserver": b"server",
        }
        for relative, contents in payloads.items():
            target = stage / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(contents)
        lines = [
            MODULE.BUNDLE_MAGIC,
            "bundleId=wine-box64-arm64-baseline-1",
            "hostAbi=arm64-v8a",
            "guestArchitectures=x86_64",
            "wineRevision=fixture",
            "box64Revision=fixture",
            "winlatorReferenceRevision=fixture",
        ]
        for relative, contents in payloads.items():
            digest = hashlib.sha256(contents).hexdigest()
            lines.append(f"file={digest}\tx\t{relative}")
        (stage / MODULE.INVENTORY_NAME).write_text("\n".join(lines) + "\n", encoding="utf-8")
        return stage


if __name__ == "__main__":
    unittest.main()
