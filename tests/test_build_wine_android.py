import importlib.util
import os
import struct
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).parents[1]


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


BUILD = load("build_wine_android", ROOT / "tools/build_wine_android.py")
VERIFY = load("verify_wine_android", ROOT / "tools/verify_wine_android.py")


class BuildWineAndroidTest(unittest.TestCase):
    def test_target_environment_separates_android_and_pe_compilers(self):
        env = BUILD.target_environment(
            {"PATH": "/system-path", "KEEP": "yes"},
            Path("/ndk"),
            Path("/llvm-mingw"),
            Path("/host-tools/flex"),
        )

        self.assertEqual("x86_64-linux-android29-clang", env["CC"])
        self.assertEqual("x86_64-w64-mingw32-gcc", env["x86_64_CC"])
        self.assertEqual(BUILD.TARGET_CFLAGS, env["CFLAGS"])
        self.assertEqual("no", env["enable_wineandroid_drv"])
        self.assertEqual("yes", env["KEEP"])
        self.assertTrue(env["PATH"].endswith(os.pathsep + "/system-path"))

    def test_target_configure_contract_is_headless_and_uses_host_tools(self):
        args = BUILD.target_configure_args(Path("/work/host-build"))

        self.assertIn("--host=x86_64-linux-android", args)
        wine_tools = next(value for value in args if value.startswith("--with-wine-tools="))
        self.assertTrue(wine_tools.replace("\\", "/").endswith("/work/host-build"))
        self.assertIn("--without-opengl", args)
        self.assertIn("--without-pulse", args)

    def test_inventory_is_deterministic_and_excludes_itself(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "bin").mkdir()
            (root / "bin/box64").write_bytes(b"box")
            (root / "readme").write_text("text", encoding="utf-8")
            BUILD.write_inventory(root, {"wine": "a" * 40, "box64": "b" * 40})

            first = (root / "bundle.inventory").read_text(encoding="utf-8")
            (root / "bundle.inventory").unlink()
            BUILD.write_inventory(root, {"wine": "a" * 40, "box64": "b" * 40})

            self.assertEqual(first, (root / "bundle.inventory").read_text(encoding="utf-8"))
            self.assertNotIn("bundle.inventory", first)
            self.assertIn("\tx\tbin/box64", first)

    def test_pe_machine_requires_pe32_plus_amd64(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "sample.dll"
            data = bytearray(0x80 + 26)
            data[:2] = b"MZ"
            struct.pack_into("<I", data, 0x3C, 0x80)
            data[0x80:0x84] = b"PE\0\0"
            struct.pack_into("<H", data, 0x84, 0x8664)
            struct.pack_into("<H", data, 0x98, 0x20B)
            path.write_bytes(data)

            self.assertEqual(0x8664, VERIFY.pe_machine(path))


if __name__ == "__main__":
    unittest.main()
