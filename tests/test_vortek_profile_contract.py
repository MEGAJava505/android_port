import tempfile
import unittest
from pathlib import Path

from tools.vortek_profile_contract import MIRRORED_PROTOCOL_FILES, validate_mirrors


class VortekProfileContractTest(unittest.TestCase):
    def test_exact_protocol_mirrors_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            guest = root / "guest"
            app = root / "app"
            for index, (guest_relative, app_relative) in enumerate(MIRRORED_PROTOCOL_FILES):
                value = f"protocol-{index}".encode()
                guest_file = guest / guest_relative
                app_file = app / app_relative
                guest_file.parent.mkdir(parents=True, exist_ok=True)
                app_file.parent.mkdir(parents=True, exist_ok=True)
                guest_file.write_bytes(value)
                app_file.write_bytes(value)
            errors, notes = validate_mirrors(guest, app)
            self.assertEqual([], errors)
            self.assertEqual(len(MIRRORED_PROTOCOL_FILES), len(notes))

    def test_single_byte_protocol_drift_fails(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            guest = root / "guest"
            app = root / "app"
            for guest_relative, app_relative in MIRRORED_PROTOCOL_FILES:
                guest_file = guest / guest_relative
                app_file = app / app_relative
                guest_file.parent.mkdir(parents=True, exist_ok=True)
                app_file.parent.mkdir(parents=True, exist_ok=True)
                guest_file.write_bytes(b"same")
                app_file.write_bytes(b"same")
            changed = app / MIRRORED_PROTOCOL_FILES[0][1]
            changed.write_bytes(b"different")
            errors, _ = validate_mirrors(guest, app)
            self.assertEqual(1, len(errors))
            self.assertIn("protocol drift", errors[0])


if __name__ == "__main__":
    unittest.main()
