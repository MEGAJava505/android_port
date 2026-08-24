#!/usr/bin/env python3
"""Create deterministic, redistributable RGSS1/2/3 device-smoke projects."""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import struct
import wave
import zipfile
import zlib
from dataclasses import dataclass
from pathlib import Path


FIXTURE_VERSION = 2
ZIP_TIMESTAMP = (1980, 1, 1, 0, 0, 0)
SAMPLE_RATE = 22_050
WAV_FRAMES = SAMPLE_RATE // 5


@dataclass(frozen=True)
class RgssFixture:
    fixture_id: str
    engine: str
    library: str
    scripts_path: str
    save_name: str
    compatibility_module: bool = False


FIXTURES = (
    RgssFixture("rgss1", "RPG_MAKER_XP", "RGSS104E.dll", "Data/Scripts.rxdata", "Save01.rxdata"),
    RgssFixture("rgss2", "RPG_MAKER_VX", "RGSS202E.dll", "Data/Scripts.rvdata", "Save01.rvdata"),
    RgssFixture("rgss3", "RPG_MAKER_VX_ACE", "RGSS301.dll", "Data/Scripts.rvdata2", "Save01.rvdata2"),
    RgssFixture(
        "rgss3-compat",
        "RPG_MAKER_VX_ACE",
        "RGSS301.dll",
        "Data/Scripts.rvdata2",
        "Save01.rvdata2",
        compatibility_module=True,
    ),
)


def _marshal_fixnum(value: int) -> bytes:
    """Encode the integer payload shared by Marshal lengths and Fixnum values."""
    if value == 0:
        return b"\x00"
    if 0 < value < 123:
        return bytes((value + 5,))
    if -124 < value < 0:
        return bytes(((value - 5) & 0xFF,))
    if value > 0:
        width = max(1, (value.bit_length() + 7) // 8)
        if width > 4:
            raise ValueError("Marshal Fixnum is too large")
        return bytes((width,)) + value.to_bytes(width, "little", signed=False)
    for width in range(1, 5):
        if value >= -(1 << (width * 8 - 1)):
            return bytes(((256 - width) & 0xFF,)) + value.to_bytes(width, "little", signed=True)
    raise ValueError("Marshal Fixnum is too small")


def _marshal_string(value: bytes) -> bytes:
    return b'"' + _marshal_fixnum(len(value)) + value


def build_scripts_archive(script: bytes) -> bytes:
    """Build Marshal.dump([[1, name, Zlib.deflate(script)]]) without host Ruby."""
    compressed = zlib.compress(script, level=9)
    entry = b"[" + _marshal_fixnum(3)
    entry += b"i" + _marshal_fixnum(1)
    entry += _marshal_string(b"Android Port Smoke")
    entry += _marshal_string(compressed)
    return b"\x04\x08[" + _marshal_fixnum(1) + entry


class _MarshalReader:
    def __init__(self, data: bytes) -> None:
        self.data = data
        self.offset = 0

    def take(self, size: int) -> bytes:
        end = self.offset + size
        if size < 0 or end > len(self.data):
            raise ValueError("truncated Marshal payload")
        value = self.data[self.offset:end]
        self.offset = end
        return value

    def fixnum(self) -> int:
        first = self.take(1)[0]
        signed = first if first < 128 else first - 256
        if signed == 0:
            return 0
        if 5 <= signed <= 127:
            return signed - 5
        if -128 <= signed <= -5:
            return signed + 5
        if 1 <= signed <= 4:
            return int.from_bytes(self.take(signed), "little", signed=False)
        if -4 <= signed <= -1:
            return int.from_bytes(self.take(-signed), "little", signed=True)
        raise ValueError("invalid Marshal Fixnum width")

    def expect(self, marker: bytes) -> None:
        if self.take(len(marker)) != marker:
            raise ValueError(f"expected Marshal marker {marker!r}")

    def string(self) -> bytes:
        self.expect(b'"')
        return self.take(self.fixnum())


def parse_scripts_archive(data: bytes) -> tuple[int, str, bytes]:
    """Strictly parse the intentionally small Marshal subset emitted above."""
    reader = _MarshalReader(data)
    reader.expect(b"\x04\x08[")
    if reader.fixnum() != 1:
        raise ValueError("smoke archive must contain exactly one script")
    reader.expect(b"[")
    if reader.fixnum() != 3:
        raise ValueError("smoke script entry must have three fields")
    reader.expect(b"i")
    script_id = reader.fixnum()
    name = reader.string().decode("ascii")
    compressed = reader.string()
    if reader.offset != len(data):
        raise ValueError("trailing Marshal data")
    try:
        script = zlib.decompress(compressed)
    except zlib.error as exc:
        raise ValueError("invalid compressed RGSS script") from exc
    return script_id, name, script


def ruby_script(fixture: RgssFixture) -> bytes:
    marker = f"android-port-{fixture.fixture_id}-smoke-v{FIXTURE_VERSION}"
    text_probe = "Café" if fixture.engine == "RPG_MAKER_XP" else "Порт"
    checks = '''
strict_failure = false
begin
  Win32API.new("notalibrary", "not_a_function", "", "i")
rescue RuntimeError
  strict_failure = true
end
raise "unknown Win32 binding was not rejected" unless strict_failure

window = Win32API.new("user32", "FindWindow", "pp", "i")
raise "safe user32 shim failed" unless window.call("RGSS Player", 0) == 42
raise "capitalized Win32API.Call bypassed shim" unless window.Call("RGSS Player", 0) == 42

xinput = Win32API.new("XINPUT1_3", "XInputGetState", "IP", "L")
xinput_state = "\\xff" * 16
raise "XInput fallback status failed" unless xinput.call(0, xinput_state) == 1167
raise "XInput fallback buffer failed" unless xinput_state == "\\0" * 16

raise "KGL2 wrapper failed" unless Win32API.new("System/KGL2.klib", "kglVersion", "", "i").call == 200

bitmap_probe = Bitmap.new(2, 2)
native_rgba = ([0x11, 0x22, 0x33, 0xff] * 4).pack("C*")
expected_bgra = ([0x33, 0x22, 0x11, 0xff] * 4).pack("C*")
bitmap_probe.raw_data = native_rgba
raw = bitmap_probe.get_data
raise "Bitmap raw-data size failed" unless raw.bytesize == 16
raise "Bitmap RGBA/BGRA conversion failed" unless raw == expected_bgra
raw.setbyte(0, raw.getbyte(0) ^ 0xff)
bitmap_probe.set_data(raw)
raise "Bitmap raw-data round trip failed" unless bitmap_probe.get_data == raw
bitmap_probe.dispose
'''
    body = f'''save_name = "{fixture.save_name}"
marker = "{marker}"
run_number = 1
if File.exist?(save_name)
  previous = File.open(save_name, "rb") {{ |file| file.read }}
  match = previous.match(/run=(\\d+)/)
  run_number = match ? match[1].to_i + 1 : 2
end

rtp_probe = Bitmap.new("Graphics/Pictures/rtp-smoke.png")
raise "configured RTP image was not resolved" unless rtp_probe.width == 8 && rtp_probe.height == 8
rtp_probe.dispose

sprite = Sprite.new
sprite.bitmap = Bitmap.new(160, 120)
sprite.x = 32
sprite.y = 32
sprite.bitmap.fill_rect(0, 0, 160, 120, Color.new(230, 170, 30, 255))
label = "{text_probe}"
text_bounds = sprite.bitmap.text_size(label)
raise "font/encoding probe did not produce text metrics" unless text_bounds.width > 0 && text_bounds.height > 0
sprite.bitmap.draw_text(0, 0, 160, 40, label, 1)

input_confirmed = false
600.times do
  Input.update
  if Input.trigger?(Input::C)
    input_confirmed = true
    break
  end
  Graphics.update
end
raise "Android confirm input was not delivered to RGSS" unless input_confirmed

color = run_number == 1 ? Color.new(40, 210, 90, 255) : Color.new(40, 130, 240, 255)
sprite.bitmap.fill_rect(0, 0, 160, 120, color)
Audio.se_play("Audio/SE/smoke", 80, 100)

120.times do
  Input.update
  Graphics.update
end

File.open(save_name, "wb") do |file|
  file.write(marker + "\\nrun=" + run_number.to_s + "\\ninput=confirmed\\n")
end
sprite.bitmap.dispose
sprite.dispose
exit
'''
    if fixture.compatibility_module:
        source = '''# Generated Android Port MKXP compatibility smoke fixture. Public-domain test code.
rgss_main do
''' + checks + body + '''end
'''
    else:
        source = "# Generated Android Port MKXP smoke fixture. Public-domain test code.\n" + body
    encoding = "windows-1252" if fixture.engine == "RPG_MAKER_XP" else "utf-8"
    return source.encode(encoding)


def game_ini(fixture: RgssFixture) -> bytes:
    lines = (
        "[Game]",
        f"Library={fixture.library}",
        f"Scripts={fixture.scripts_path.replace('/', chr(92))}",
        f"Title=Android Port {fixture.fixture_id.upper()} Smoke",
        "RTP1=AndroidPortSmoke",
        "RTP2=",
        "RTP3=",
        "",
    )
    return "\r\n".join(lines).encode("ascii")


def smoke_wav() -> bytes:
    pcm = bytearray()
    frequency = 880
    for sample_index in range(WAV_FRAMES):
        half_wave = (sample_index * frequency * 2) // SAMPLE_RATE
        sample = 7_000 if half_wave % 2 == 0 else -7_000
        pcm.extend(struct.pack("<h", sample))
    output = io.BytesIO()
    with wave.open(output, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(SAMPLE_RATE)
        wav.writeframes(bytes(pcm))
    return output.getvalue()


def _png_chunk(chunk_type: bytes, payload: bytes) -> bytes:
    checksum = zlib.crc32(chunk_type + payload) & 0xFFFFFFFF
    return struct.pack(">I", len(payload)) + chunk_type + payload + struct.pack(">I", checksum)


def smoke_png() -> bytes:
    width = 8
    height = 8
    pixel = bytes((180, 50, 220, 255))
    scanlines = b"".join(b"\0" + pixel * width for _ in range(height))
    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", header)
        + _png_chunk(b"IDAT", zlib.compress(scanlines, level=9))
        + _png_chunk(b"IEND", b"")
    )


def verify_smoke_png(data: bytes) -> None:
    if not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("invalid PNG signature")
    offset = 8
    chunks: dict[bytes, bytes] = {}
    order: list[bytes] = []
    while offset < len(data):
        if len(data) - offset < 12:
            raise ValueError("truncated PNG chunk")
        length = struct.unpack(">I", data[offset:offset + 4])[0]
        chunk_type = data[offset + 4:offset + 8]
        end = offset + 12 + length
        if end > len(data):
            raise ValueError("truncated PNG payload")
        payload = data[offset + 8:offset + 8 + length]
        expected_crc = struct.unpack(">I", data[offset + 8 + length:end])[0]
        if zlib.crc32(chunk_type + payload) & 0xFFFFFFFF != expected_crc:
            raise ValueError("invalid PNG CRC")
        chunks[chunk_type] = chunks.get(chunk_type, b"") + payload
        order.append(chunk_type)
        offset = end
    if order != [b"IHDR", b"IDAT", b"IEND"]:
        raise ValueError("unexpected PNG chunk order")
    if chunks[b"IHDR"] != struct.pack(">IIBBBBB", 8, 8, 8, 6, 0, 0, 0):
        raise ValueError("unexpected PNG format")
    scanlines = zlib.decompress(chunks[b"IDAT"])
    if len(scanlines) != 8 * (1 + 8 * 4) or any(scanlines[row * 33] != 0 for row in range(8)):
        raise ValueError("unexpected PNG scanlines")


def fixture_files(fixture: RgssFixture) -> dict[str, bytes]:
    return {
        "Audio/SE/smoke.wav": smoke_wav(),
        "Game.ini": game_ini(fixture),
        "RTP/AndroidPortSmoke/Graphics/Pictures/rtp-smoke.png": smoke_png(),
        fixture.scripts_path: build_scripts_archive(ruby_script(fixture)),
    }


def _sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _write_file(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_bytes(data)
    os.replace(temporary, path)


def _zip_bytes(files: dict[str, bytes]) -> bytes:
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, ZIP_TIMESTAMP)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, files[name])
    return output.getvalue()


def expected_manifest() -> dict[str, object]:
    variants: list[dict[str, object]] = []
    for fixture in FIXTURES:
        files = fixture_files(fixture)
        archive = _zip_bytes(files)
        variants.append(
            {
                "id": fixture.fixture_id,
                "engine": fixture.engine,
                "library": fixture.library,
                "scriptsPath": fixture.scripts_path,
                "saveName": fixture.save_name,
                "compatibilityModule": fixture.compatibility_module,
                "requiresConfirmInput": True,
                "archive": f"{fixture.fixture_id}-smoke.zip",
                "archiveSha256": _sha256(archive),
                "files": {name: _sha256(files[name]) for name in sorted(files)},
                "firstRun": {"color": "green", "saveRun": 1},
                "subsequentRun": {"color": "blue", "saveRun": "increments"},
            }
        )
    return {"schemaVersion": 1, "fixtureVersion": FIXTURE_VERSION, "variants": variants}


def create_fixtures(output: Path, archives_only: bool = False) -> None:
    output.mkdir(parents=True, exist_ok=True)
    for fixture in FIXTURES:
        files = fixture_files(fixture)
        if not archives_only:
            for relative, data in files.items():
                _write_file(output / fixture.fixture_id / relative, data)
        _write_file(output / f"{fixture.fixture_id}-smoke.zip", _zip_bytes(files))
    manifest = json.dumps(expected_manifest(), indent=2, sort_keys=True).encode("utf-8") + b"\n"
    _write_file(output / "manifest.json", manifest)


def verify_fixtures(output: Path, archives_only: bool = False) -> None:
    expected = expected_manifest()
    manifest_path = output / "manifest.json"
    if not manifest_path.is_file():
        raise ValueError(f"missing fixture manifest: {manifest_path}")
    actual_manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if actual_manifest != expected:
        raise ValueError("fixture manifest differs from deterministic expectation")

    for fixture in FIXTURES:
        files = fixture_files(fixture)
        if not archives_only:
            for relative, expected_bytes in files.items():
                actual = (output / fixture.fixture_id / relative).read_bytes()
                if actual != expected_bytes:
                    raise ValueError(f"fixture file differs: {fixture.fixture_id}/{relative}")

        archive_path = output / f"{fixture.fixture_id}-smoke.zip"
        archive_bytes = archive_path.read_bytes()
        if archive_bytes != _zip_bytes(files):
            raise ValueError(f"archive is not deterministic: {archive_path}")
        with zipfile.ZipFile(io.BytesIO(archive_bytes)) as archive:
            if archive.namelist() != sorted(files):
                raise ValueError(f"unexpected ZIP entries: {archive_path}")
            for name, expected_bytes in files.items():
                if archive.read(name) != expected_bytes:
                    raise ValueError(f"ZIP content differs: {archive_path}!/{name}")

        script_id, script_name, script = parse_scripts_archive(files[fixture.scripts_path])
        if (script_id, script_name, script) != (1, "Android Port Smoke", ruby_script(fixture)):
            raise ValueError(f"invalid RGSS script archive: {fixture.fixture_id}")
        with wave.open(io.BytesIO(files["Audio/SE/smoke.wav"]), "rb") as wav:
            actual_wav = (wav.getnchannels(), wav.getsampwidth(), wav.getframerate(), wav.getnframes())
            if actual_wav != (1, 2, SAMPLE_RATE, WAV_FRAMES):
                raise ValueError(f"invalid WAV parameters: {fixture.fixture_id}")
        verify_smoke_png(files["RTP/AndroidPortSmoke/Graphics/Pictures/rtp-smoke.png"])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=Path("build/rgss-smoke-fixtures"))
    parser.add_argument("--archives-only", action="store_true")
    parser.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()

    output = args.output.resolve()
    if not args.verify_only:
        create_fixtures(output, archives_only=args.archives_only)
    verify_fixtures(output, archives_only=args.archives_only)
    action = "Verified" if args.verify_only else "Created and verified"
    print(f"{action} RGSS1/2/3 smoke fixtures in {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
