import importlib.util
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).parents[1] / "tools" / "build_box64_android.py"
SPEC = importlib.util.spec_from_file_location("build_box64_android", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(MODULE)


class BuildBox64AndroidTest(unittest.TestCase):
    def test_exact_upstream_git_head_commands_are_replaced(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "CMakeLists.txt"
            source.write_text(
                "before\n" + MODULE.GIT_HEAD_COMMAND + "\nmiddle\n" + MODULE.GIT_HEAD_COMMAND + "\nafter\n",
                encoding="utf-8",
            )

            MODULE.patch_cmake(root)

            patched = source.read_text(encoding="utf-8")
            self.assertNotIn("COMMAND sh -c", patched)
            self.assertEqual(2, patched.count("ANDROID_PORT_BOX64_GIT_HEAD_WRITER"))

    def test_patch_rejects_upstream_pattern_drift(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "CMakeLists.txt").write_text("changed upstream", encoding="utf-8")

            with self.assertRaisesRegex(RuntimeError, "pattern drifted"):
                MODULE.patch_cmake(root)


if __name__ == "__main__":
    unittest.main()
