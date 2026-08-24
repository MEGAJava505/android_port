#!/usr/bin/env python3
"""Verify acquired pins/licenses and Android MKXP ELF ABI/linkage/alignment."""

from __future__ import annotations

import argparse
import re
import subprocess
import tomllib
from pathlib import Path

EXPECTED_MACHINES = {"arm64-v8a": "AArch64", "x86_64": "Advanced Micro Devices X86-64"}
REQUIRED_STATIC_SYMBOLS = {
    "SDL_GetVersion",
    "PHYSFS_getLinkedVersion",
    "TTF_Linked_Version",
    "IMG_Linked_Version",
    "FT_Init_FreeType",
    "hb_version",
    "pixman_version",
    "uchardet_new",
    "libiconv_open",
    "libiconv",
    "libiconv_close",
    "locale_charset",
    "ogg_sync_init",
    "vorbis_info_init",
    "th_info_init",
    "Sound_GetLinkedVersion",
    "ruby_init",
    "ruby_options",
    "ruby_cleanup",
    "Init_ext",
    "Init_zlib",
    "Init_objspace",
    "Init_encdb",
    "Init_transdb",
    "Java_org_libsdl_app_SDLActivity_nativeRunMain",
    "Java_org_libsdl_app_SDLActivity_nativeGetVersion",
    "AndroidPortMkxpMain",
    "SDL_main",
    "rgssThreadFun",
    "mriBindingExecute",
    "SharedState12initInstance",
}
REQUIRED_SHARED_LIBRARIES = {"libopenal.so"}
REQUIRED_RUNTIME_STRINGS = {"ANDROID_PORT_MKXP_CONFIG", "ANDROID_PORT_RGSS_ENCODING"}


def run(*args: str, cwd: Path | None = None) -> str:
    return subprocess.check_output(args, cwd=cwd, text=True, stderr=subprocess.STDOUT)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=Path("third_party/components.toml"))
    parser.add_argument("--source-cache", type=Path, default=Path("third_party/src"))
    parser.add_argument("--readelf", type=Path, required=True)
    parser.add_argument("--native-root", type=Path, default=Path("runtime-mkxp/build/intermediates/cxx/Debug"))
    args = parser.parse_args()

    components = tomllib.loads(args.manifest.read_text(encoding="utf-8"))["component"]
    acquired = {
        "mkxp-z engine source": "mkxp-z",
        "Ruby MRI": "Ruby",
        "SDL2": "SDL2",
        "SDL2_image": "SDL2_image",
        "SDL2_ttf": "SDL2_ttf",
        "SDL_sound": "SDL_sound",
        "PhysicsFS": "PhysicsFS",
        "OpenAL Soft": "OpenAL-Soft",
        "FreeType": "FreeType",
        "HarfBuzz": "HarfBuzz",
        "libogg": "libogg",
        "libvorbis": "libvorbis",
        "libtheora": "libtheora",
        "libjpeg-turbo": "libjpeg-turbo",
    }
    by_name = {item["name"]: item for item in components}
    errors: list[str] = []
    for name, directory in acquired.items():
        component = by_name[name]
        checkout = args.source_cache / directory
        if not checkout.is_dir():
            errors.append(f"{name}: checkout missing")
            continue
        actual = run("git", "rev-parse", "HEAD", cwd=checkout).strip()
        if actual != component["revision"]:
            errors.append(f"{name}: revision mismatch {actual}")
        for license_file in component.get("license_files", []):
            if not (checkout / license_file).is_file():
                errors.append(f"{name}: missing license {license_file}")

    for abi, machine in EXPECTED_MACHINES.items():
        candidates = list(args.native_root.glob(f"*/obj/{abi}/libmkxp_runtime.so"))
        if len(candidates) != 1:
            errors.append(f"{abi}: expected one libmkxp_runtime.so, found {len(candidates)}")
            continue
        elf = candidates[0]
        header = run(str(args.readelf), "-hW", str(elf))
        program = run(str(args.readelf), "-lW", str(elf))
        dynamic = run(str(args.readelf), "-dW", str(elf))
        symbols = run(str(args.readelf), "-sW", str(elf))
        read_only_data = run(str(args.readelf), "-p", ".rodata", str(elf))
        if f"Machine:                           {machine}" not in header:
            errors.append(f"{abi}: wrong ELF machine")
        aligns = re.findall(r"^\s*LOAD\s+.*\s(0x[0-9a-f]+)\s*$", program, re.MULTILINE)
        if not aligns or any(int(value, 16) < 0x4000 for value in aligns):
            errors.append(f"{abi}: LOAD alignment below 16 KiB: {aligns}")
        forbidden_shared = ("libSDL2.so", "libphysfs.so", "libSDL2_ttf.so", "libfreetype.so", "libharfbuzz.so")
        linked_shared = [name for name in forbidden_shared if name in dynamic]
        if linked_shared:
            errors.append(f"{abi}: dependency slice is not statically linked: {linked_shared}")
        missing_shared = sorted(name for name in REQUIRED_SHARED_LIBRARIES if name not in dynamic)
        if missing_shared:
            errors.append(f"{abi}: required replaceable shared libraries missing: {missing_shared}")
        missing_symbols = sorted(symbol for symbol in REQUIRED_STATIC_SYMBOLS if symbol not in symbols)
        if missing_symbols:
            errors.append(f"{abi}: required dependency symbols missing: {missing_symbols}")
        missing_strings = sorted(value for value in REQUIRED_RUNTIME_STRINGS if value not in read_only_data)
        if missing_strings:
            errors.append(f"{abi}: required runtime hooks missing: {missing_strings}")

    if errors:
        print("MKXP native verification failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Verified acquired pins/licenses and arm64-v8a/x86_64 ELF ABI, static linkage, and 16 KiB alignment")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
