import unittest

from tools.verify_vortek_guest_android import (
    EXPECTED_EXPORTS,
    EXPECTED_PATCHED_FILES,
    validate_elf,
    validate_fixture_elf,
    validate_metadata,
)


VALID_HEADER = """
  Class:                             ELF64
  Type:                              DYN (Shared object file)
  Machine:                           Advanced Micro Devices X86-64
"""
VALID_PROGRAM = """
  LOAD 0x000000 0x0 0x0 0x100 0x100 R E 0x4000
  LOAD 0x004000 0x4000 0x4000 0x100 0x100 RW 0x4000
  GNU_STACK 0x0 0x0 0x0 0x0 0x0 RW 0x0
"""
VALID_DYNAMIC = """
 Shared library: [libdl.so]
 Shared library: [liblog.so]
 Shared library: [libm.so]
 Shared library: [libc.so]
 Library soname: [libvulkan_vortek.so]
"""
VALID_SYMBOLS = "\n".join(
    f"  {index}: 00000001 1 FUNC GLOBAL DEFAULT 1 {name}"
    for index, name in enumerate(sorted(EXPECTED_EXPORTS), 1)
)
VALID_FIXTURE_PROGRAM = VALID_PROGRAM + "\n  INTERP 0x0 0x0 0x0 0x15 0x15 R 0x1\n" + \
    "      [Requesting program interpreter: /system/bin/linker64]\n"
VALID_FIXTURE_DYNAMIC = """
 Shared library: [libdl.so]
 Shared library: [libm.so]
 Shared library: [libc.so]
 FLAGS_1 NOW PIE
"""
VALID_FIXTURE_CONTENT = b"\n".join(
    (
        b"ANDROID_PORT_VORTEK_CONTEXT_OK",
        b"ANDROID_PORT_VORTEK_FRAME_OK",
        b"vk_icdGetInstanceProcAddr",
        b"vkCreateInstance",
        b"vkQueuePresentKHR",
        b"completion-barrier-failed",
        b"x" * 4096,
    )
)
VALID_METADATA = {
    "abi": "x86_64",
    "androidApi": 29,
    "artifact": "lib/libvulkan_vortek.so",
    "artifactSha256": "a" * 64,
    "component": "Vortek guest ICD",
    "contextFixture": "bin/vortek_context_fixture",
    "contextFixtureSha256": "c" * 64,
    "diagnosticFixtureOnly": True,
    "icd": "share/vulkan/icd.d/android-port-vortek-x86_64.json",
    "ndkRevision": "28.2.13676358",
    "patchedFiles": EXPECTED_PATCHED_FILES,
    "sourceArchiveSha256": "b" * 64,
    "sourceRevision": "ab7329c4b445a4abd9b9af91b8148e1ca41464fa",
    "stripped": True,
    "vulkanHeaderVersion": 302,
    "vulkanHeadersRevision": "36872f9062b17b1a30b8ed1d81ca5ea6bb608a72",
}


class VortekGuestVerifierTest(unittest.TestCase):
    def test_valid_contract_passes(self):
        self.assertEqual(
            [],
            validate_elf(
                VALID_HEADER,
                VALID_PROGRAM,
                VALID_DYNAMIC,
                VALID_SYMBOLS,
                ".dynsym .text",
            ),
        )
        self.assertEqual([], validate_metadata(VALID_METADATA, "a" * 64, "c" * 64))
        self.assertEqual(
            [],
            validate_fixture_elf(
                VALID_HEADER,
                VALID_FIXTURE_PROGRAM,
                VALID_FIXTURE_DYNAMIC,
                "",
                ".dynsym .text",
                VALID_FIXTURE_CONTENT,
            ),
        )

    def test_wrong_abi_dependency_exports_and_alignment_fail(self):
        errors = validate_elf(
            VALID_HEADER.replace("Advanced Micro Devices X86-64", "AArch64"),
            VALID_PROGRAM.replace("0x4000", "0x1000"),
            VALID_DYNAMIC + " Shared library: [libvulkan.so]\n",
            VALID_SYMBOLS.replace("vk_icdGetInstanceProcAddr", "Java_bad_export"),
            ".dynsym .symtab .debug_info",
        )
        self.assertTrue(any("x86-64" in error for error in errors))
        self.assertTrue(any("alignment" in error for error in errors))
        self.assertTrue(any("dependency" in error for error in errors))
        self.assertTrue(any("ICD exports" in error for error in errors))
        self.assertTrue(any("JNI" in error for error in errors))
        self.assertTrue(any("symbol sections" in error for error in errors))

    def test_manifest_field_or_digest_drift_fails(self):
        metadata = dict(VALID_METADATA)
        metadata["artifactSha256"] = "c" * 64
        metadata["unexpected"] = True
        errors = validate_metadata(metadata, "a" * 64, "c" * 64)
        self.assertTrue(any("artifactSha256" in error for error in errors))
        self.assertTrue(any("field inventory" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
