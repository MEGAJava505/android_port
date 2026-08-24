import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location(
    "audit_wine_profile_sources",
    ROOT / "tools" / "audit_wine_profile_sources.py",
)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
sys.modules[SPEC.name] = MODULE
SPEC.loader.exec_module(MODULE)


class WineProfileSourceAuditTest(unittest.TestCase):
    def test_repository_manifest_matches_audited_contract(self):
        self.assertEqual([], MODULE.validate_manifest(ROOT / "third_party" / "components.toml"))

    def test_revision_drift_is_rejected(self):
        original = (ROOT / "third_party" / "components.toml").read_text(encoding="utf-8")
        changed = original.replace(MODULE.CONTRACTS[1].revision, "0" * 40, 1)
        with tempfile.TemporaryDirectory() as directory:
            manifest = Path(directory) / "components.toml"
            manifest.write_text(changed, encoding="utf-8")
            errors = MODULE.validate_manifest(manifest)
        self.assertTrue(any("Vortek Vulkan bridge: revision" in error for error in errors))

    def test_display_boundary_requires_every_marker(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for relative in MODULE.DISPLAY_REQUIRED_FILES:
                path = root / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                markers = MODULE.SOURCE_MARKERS.get(relative, ())
                path.write_text("\n".join(markers), encoding="utf-8")
            self.assertEqual([], MODULE.validate_display_boundary(root))

            target = root / next(iter(MODULE.SOURCE_MARKERS))
            target.write_text("contract drift", encoding="utf-8")
            errors = MODULE.validate_display_boundary(root)
            self.assertTrue(any("display reference marker changed" in error for error in errors))

    def test_vulkan_header_version_is_exact(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            required = (
                "include/vulkan/vulkan_core.h",
                "include/vulkan/vk_icd.h",
                "include/vk_video/vulkan_video_codecs_common.h",
            )
            for relative in required:
                path = root / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("#define VK_HEADER_VERSION 302\n", encoding="utf-8")
            self.assertEqual([], MODULE.validate_vulkan_headers(root))
            (root / required[0]).write_text("#define VK_HEADER_VERSION 303\n", encoding="utf-8")
            self.assertTrue(MODULE.validate_vulkan_headers(root))


if __name__ == "__main__":
    unittest.main()
