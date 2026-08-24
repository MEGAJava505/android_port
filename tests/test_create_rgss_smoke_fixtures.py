from __future__ import annotations

import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from tools.create_rgss_smoke_fixtures import (
    FIXTURES,
    build_scripts_archive,
    create_fixtures,
    parse_scripts_archive,
    ruby_script,
    verify_fixtures,
)


class RgssSmokeFixtureTest(unittest.TestCase):
    @staticmethod
    def decode_script(fixture) -> str:
        encoding = "windows-1252" if fixture.engine == "RPG_MAKER_XP" else "utf-8"
        return ruby_script(fixture).decode(encoding)

    def test_marshal_round_trip_covers_long_compressed_strings(self) -> None:
        for fixture in FIXTURES:
            expected = ruby_script(fixture)
            script_id, name, actual = parse_scripts_archive(build_scripts_archive(expected))
            self.assertEqual(1, script_id)
            self.assertEqual("Android Port Smoke", name)
            self.assertEqual(expected, actual)

    def test_generation_is_deterministic_and_self_verifying(self) -> None:
        with tempfile.TemporaryDirectory() as first_temp, tempfile.TemporaryDirectory() as second_temp:
            first = Path(first_temp)
            second = Path(second_temp)
            create_fixtures(first)
            create_fixtures(second)
            verify_fixtures(first)
            verify_fixtures(second)

            self.assertEqual((first / "manifest.json").read_bytes(), (second / "manifest.json").read_bytes())
            for fixture in FIXTURES:
                archive_name = f"{fixture.fixture_id}-smoke.zip"
                self.assertEqual((first / archive_name).read_bytes(), (second / archive_name).read_bytes())

    def test_archives_have_project_files_at_root_and_no_windows_binary(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp)
            create_fixtures(output)
            manifest = json.loads((output / "manifest.json").read_text(encoding="utf-8"))

            self.assertEqual(4, len(manifest["variants"]))
            for fixture in FIXTURES:
                with zipfile.ZipFile(output / f"{fixture.fixture_id}-smoke.zip") as archive:
                    names = archive.namelist()
                    self.assertIn("Game.ini", names)
                    self.assertIn(fixture.scripts_path, names)
                    self.assertIn("Audio/SE/smoke.wav", names)
                    self.assertIn("RTP/AndroidPortSmoke/Graphics/Pictures/rtp-smoke.png", names)
                    self.assertFalse(any(name.lower().endswith((".exe", ".dll")) for name in names))

    def test_compatibility_fixture_exercises_audited_module(self) -> None:
        fixture = next(value for value in FIXTURES if value.compatibility_module)
        source = self.decode_script(fixture)
        self.assertIn("rgss_main do", source)
        self.assertIn("unknown Win32 binding was not rejected", source)
        self.assertIn("XInput fallback buffer failed", source)
        self.assertIn("KGL2 wrapper failed", source)
        self.assertIn("Bitmap RGBA/BGRA conversion failed", source)
        self.assertIn("Bitmap raw-data round trip failed", source)

    def test_every_fixture_requires_real_rgss_input(self) -> None:
        for fixture in FIXTURES:
            source = self.decode_script(fixture)
            self.assertIn("Input.trigger?(Input::C)", source)
            self.assertIn("Android confirm input was not delivered to RGSS", source)
            self.assertIn("input=confirmed", source)

    def test_every_fixture_exercises_rtp_font_and_generation_encoding(self) -> None:
        for fixture in FIXTURES:
            source = self.decode_script(fixture)
            self.assertIn('Bitmap.new("Graphics/Pictures/rtp-smoke.png")', source)
            self.assertIn("font/encoding probe did not produce text metrics", source)
            expected_label = "Café" if fixture.engine == "RPG_MAKER_XP" else "Порт"
            self.assertIn(expected_label, source)

    def test_archives_only_output_is_self_verifying(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp)
            create_fixtures(output, archives_only=True)
            verify_fixtures(output, archives_only=True)
            self.assertFalse(any((output / fixture.fixture_id).exists() for fixture in FIXTURES))

    def test_android_test_assets_match_the_generator(self) -> None:
        repository = Path(__file__).resolve().parents[1]
        verify_fixtures(repository / "app/src/androidTest/assets/rgss-smoke", archives_only=True)


if __name__ == "__main__":
    unittest.main()
