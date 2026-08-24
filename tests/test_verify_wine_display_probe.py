import unittest

from tools.verify_wine_display_probe import EXPECTED_JNI, validate_elf


VALID_HEADER = """
  Class:                             ELF64
  Type:                              DYN (Shared object file)
  Machine:                           AArch64
"""
VALID_PROGRAM = """
  LOAD 0x000000 0x0 0x0 0x100 0x100 R E 0x4000
  LOAD 0x004000 0x4000 0x4000 0x100 0x100 RW 0x4000
  GNU_STACK 0x0 0x0 0x0 0x0 0x0 RW 0x0
"""
VALID_DYNAMIC = """
 Shared library: [libandroid.so]
 Shared library: [libdl.so]
 Shared library: [libm.so]
 Shared library: [libc.so]
 Library soname: [libwine_display_probe.so]
"""
VALID_SYMBOLS = f"  1: 0 1 FUNC GLOBAL DEFAULT 1 {EXPECTED_JNI}\n"


class WineDisplayProbeVerifierTest(unittest.TestCase):
    def test_valid_contract_passes(self):
        self.assertEqual(
            [],
            validate_elf(VALID_HEADER, VALID_PROGRAM, VALID_DYNAMIC, VALID_SYMBOLS, ".text"),
        )

    def test_wrong_abi_dependency_export_and_alignment_fail(self):
        errors = validate_elf(
            VALID_HEADER.replace("AArch64", "X86-64"),
            VALID_PROGRAM.replace("0x4000", "0x1000"),
            VALID_DYNAMIC + " Shared library: [libvulkan.so]\n",
            VALID_SYMBOLS + " 2: 0 1 FUNC GLOBAL DEFAULT 1 Java_extra\n",
            ".text .debug_info ",
        )
        self.assertTrue(any("AArch64" in error for error in errors))
        self.assertTrue(any("alignment" in error for error in errors))
        self.assertTrue(any("dependencies" in error for error in errors))
        self.assertTrue(any("JNI exports" in error for error in errors))
        self.assertTrue(any("debug sections" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
