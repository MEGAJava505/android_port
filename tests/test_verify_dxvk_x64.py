import unittest

from tools.verify_dxvk_x64 import (
    EXPECTED_BUILD_TOOLS,
    EXPECTED_EXPORTS,
    EXPECTED_IMPORTS,
    EXPECTED_PATCHED_FILES,
    EXPECTED_SOURCE_ARCHIVES,
    validate_metadata,
    validate_pe,
)


def pe_contract(name: str) -> str:
    imports = "\n".join(f"Import {{\n  Name: {item}\n}}" for item in sorted(EXPECTED_IMPORTS[name]))
    exports = "\n".join(
        f"Export {{\n  Ordinal: {index}\n  Name: {item}\n  RVA: 0x1\n}}"
        for index, item in enumerate(sorted(EXPECTED_EXPORTS[name]), 1)
    )
    return f"""
Format: COFF-x86-64
Arch: x86_64
AddressSize: 64bit
Machine: IMAGE_FILE_MACHINE_AMD64 (0x8664)
TimeDateStamp: 1970-01-01 00:00:00 (0x0)
PointerToSymbolTable: 0x0
SymbolCount: 0
IMAGE_FILE_DLL
IMAGE_FILE_LARGE_ADDRESS_AWARE
Magic: 0x20B
IMAGE_DLL_CHARACTERISTICS_DYNAMIC_BASE
IMAGE_DLL_CHARACTERISTICS_HIGH_ENTROPY_VA
IMAGE_DLL_CHARACTERISTICS_NX_COMPAT
{imports}
{exports}
"""


class DxvkX64VerifierTest(unittest.TestCase):
    def test_valid_pe_contract_passes_for_every_dll(self):
        for name in EXPECTED_IMPORTS:
            self.assertEqual([], validate_pe(name, pe_contract(name)), name)

    def test_timestamp_import_export_and_security_drift_fail(self):
        name = "dxgi.dll"
        value = pe_contract(name)
        value = value.replace("1970-01-01 00:00:00 (0x0)", "2026-01-01 00:00:00 (0x1)")
        value = value.replace("IMAGE_DLL_CHARACTERISTICS_NX_COMPAT", "NX_MISSING")
        value += "\nImport {\n  Name: unexpected.dll\n}\n"
        value = value.replace("CreateDXGIFactory\n", "WrongExport\n", 1)
        errors = validate_pe(name, value)
        self.assertTrue(any("TimeDateStamp" in error for error in errors))
        self.assertTrue(any("NX_COMPAT" in error for error in errors))
        self.assertTrue(any("import set" in error for error in errors))
        self.assertTrue(any("export set" in error for error in errors))

    def test_manifest_digest_drift_fails(self):
        artifacts = {"bin/d3d9.dll": "a" * 64}
        metadata = {
            "architecture": "x86_64",
            "artifacts": artifacts,
            "buildTools": EXPECTED_BUILD_TOOLS,
            "component": "DXVK",
            "disabledFeatures": ["d3d8", "win32", "tests", "linker-build-id"],
            "llvmMingwArchiveSha256": "534b92e067b22a6b4441f48ae9240a3341b17825d04d577eab0cf85c44b4deda",
            "llvmMingwVersion": "20260616",
            "patchedFiles": EXPECTED_PATCHED_FILES,
            "sourceArchives": EXPECTED_SOURCE_ARCHIVES,
            "sourceDateEpoch": "1744024224",
            "sourceRevision": "2b1a284f8453baa2bd193709b67e5183074c74ba",
            "stripped": True,
            "version": "2.6.1",
        }
        self.assertEqual([], validate_metadata(metadata, artifacts))
        metadata["version"] = "drift"
        self.assertTrue(any("version" in error for error in validate_metadata(metadata, artifacts)))


if __name__ == "__main__":
    unittest.main()
