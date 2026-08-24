import unittest

from tools.verify_vortek_host_android import (
    EXPECTED_EXPORTS,
    EXPECTED_PATCHED_FILES,
    validate_elf,
    validate_metadata,
)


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
 Shared library: [liblog.so]
 Shared library: [libm.so]
 Shared library: [libc.so]
 Library soname: [libwine_vortek_host.so]
"""
VALID_SYMBOLS = "\n".join(
    f"  {index}: 00000001 1 FUNC GLOBAL DEFAULT 1 {name}"
    for index, name in enumerate(sorted(EXPECTED_EXPORTS), 1)
)
VALID_STRINGS = "\n".join(
    (
        "/data/user/0/io.github.megajava505.androidport/",
        "android-port-vortek-diagnostic:SO_PEERCRED:same-UID:single-client",
        "libvulkan.so",
        "Vortek (%s)",
        "/data/user/0/io.github.megajava505.androidport/cache/vortek",
        "vkCreateInstance",
    )
)
VALID_METADATA = {
    "abi": "arm64-v8a",
    "androidApi": 29,
    "artifact": "lib/libwine_vortek_host.so",
    "artifactSha256": "a" * 64,
    "component": "Vortek Android host",
    "contextEntryPointsExposed": True,
    "diagnosticServerOnly": True,
    "ndkRevision": "28.2.13676358",
    "patchedFiles": EXPECTED_PATCHED_FILES,
    "sourceArchiveSha256": "b" * 64,
    "sourceRevision": "86b60043afee150b9bd3567d24abe349d8a723c4",
    "stripped": True,
    "systemVulkanOnly": True,
    "vulkanHeaderVersion": 302,
    "vulkanHeadersRevision": "36872f9062b17b1a30b8ed1d81ca5ea6bb608a72",
}


class VortekHostVerifierTest(unittest.TestCase):
    def test_valid_contract_passes(self):
        self.assertEqual(
            [],
            validate_elf(
                VALID_HEADER,
                VALID_PROGRAM,
                VALID_DYNAMIC,
                VALID_SYMBOLS,
                ".dynsym .text",
                VALID_STRINGS,
                250_000,
            ),
        )
        self.assertEqual([], validate_metadata(VALID_METADATA, "a" * 64))

    def test_wrong_surface_dependency_exports_and_eliminated_host_fail(self):
        errors = validate_elf(
            VALID_HEADER.replace("AArch64", "Advanced Micro Devices X86-64"),
            VALID_PROGRAM.replace("0x4000", "0x1000"),
            VALID_DYNAMIC + " Shared library: [libvulkan.so]\n",
            VALID_SYMBOLS + "\n  2: 1 1 FUNC GLOBAL DEFAULT 1 Java_com_winlator_bad",
            ".dynsym .symtab .debug_info",
            VALID_STRINGS + "\n/data/data/com.winlator\nadrenotools_open_libvulkan",
            8_000,
        )
        self.assertTrue(any("AArch64" in error for error in errors))
        self.assertTrue(any("alignment" in error for error in errors))
        self.assertTrue(any("dependency" in error for error in errors))
        self.assertTrue(any("JNI export" in error for error in errors))
        self.assertTrue(any("linker-eliminated" in error for error in errors))
        self.assertTrue(any("forbidden imported" in error for error in errors))

    def test_manifest_field_or_digest_drift_fails(self):
        metadata = dict(VALID_METADATA)
        metadata["artifactSha256"] = "c" * 64
        metadata["contextEntryPointsExposed"] = False
        metadata["diagnosticServerOnly"] = False
        metadata["unexpected"] = True
        errors = validate_metadata(metadata, "a" * 64)
        self.assertTrue(any("artifactSha256" in error for error in errors))
        self.assertTrue(any("contextEntryPointsExposed" in error for error in errors))
        self.assertTrue(any("diagnosticServerOnly" in error for error in errors))
        self.assertTrue(any("field inventory" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
