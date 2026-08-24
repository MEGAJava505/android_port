import tempfile
import unittest
from pathlib import Path

from tools.build_dxvk_x64 import apply_llvm22_compatibility


SOURCE = """void build() {
    auto iter = m_shaderLibraries.emplace(
      std::piecewise_construct,
      std::tuple(),
      std::tuple(m_device, this, key, layout));
}
"""


class DxvkX64BuildAdaptationTest(unittest.TestCase):
    def test_exact_libcxx22_key_tuple_fix_is_applied(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            target = root / "src/dxvk/dxvk_pipemanager.cpp"
            target.parent.mkdir(parents=True)
            target.write_text(SOURCE, encoding="utf-8")
            hashes = apply_llvm22_compatibility(root)
            self.assertIn("std::tuple(key)", target.read_text(encoding="utf-8"))
            self.assertEqual({"src/dxvk/dxvk_pipemanager.cpp"}, set(hashes))

    def test_second_adaptation_fails_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            target = root / "src/dxvk/dxvk_pipemanager.cpp"
            target.parent.mkdir(parents=True)
            target.write_text(SOURCE, encoding="utf-8")
            apply_llvm22_compatibility(root)
            with self.assertRaises(RuntimeError):
                apply_llvm22_compatibility(root)


if __name__ == "__main__":
    unittest.main()
