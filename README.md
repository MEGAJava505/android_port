# Android Port

Android Port is an open development project for importing user-owned PC indie games, detecting their engine, and selecting the lightest compatible Android runtime. A declarative compatibility adapter can fix known game-specific issues; Wine/Box64 remains the fallback for Windows-dependent builds.

The project does **not** distribute games, bypass DRM, scrape storefronts, or include proprietary runtime files. Users supply their own local game files.

## Current milestone

The repository currently contains the first vertical slice:

- a Kotlin/Jetpack Compose Android shell;
- folder, standalone file and ZIP/7z/TAR selection through Android Storage Access Framework;
- bounded, non-executing file indexing;
- an atomically persisted local library containing metadata and URI references, never game data;
- transactional, fingerprint-versioned working copies in app-managed storage;
- engine detection for Ren'Py, RPG Maker, HTML5, LÖVE, Godot, Unity, GameMaker, Unreal and generic Windows PE layouts;
- passive PE metadata parsing and versioned fingerprints from structure plus selected file hashes;
- bounded Ren'Py metadata probing that selects a concrete version channel when the game proves one;
- bounded RPG Maker `Game.ini` probing that reports RGSS library and user-supplied RTP requirements;
- validated runtime manifest and compatibility recipe schemas v1;
- bounded signed runtime-package import through SAF, with a verified installed-runtime list;
- per-game runtime-route status using installed manifests, device ABI/API and native page size;
- an initial offline, per-game-profile WebView runner for HTML5 and RPG Maker MV/MZ;
- an optional external LÖVE handoff for user-owned `.love` files and prepared LÖVE folders/archives when `org.love2d.android` is installed;
- JVM unit tests using synthetic game structures only.

No release signing key is pinned yet, so external runtime packages with unknown keys are deliberately rejected. Device validation of the Web runner, runtime release-key selection, specialized runtime modules and Wine integration remain pending. See [deep-research-report.md](deep-research-report.md) for the full research and implementation plan.

## Build

Requirements:

- JDK 17 or newer;
- Gradle Wrapper 9.5.0 (downloaded and checksum-verified automatically);
- Android SDK Platform 36 and Build Tools 36.0.0;
- an ARM64 Android 10+ device or emulator for the app.

```bash
./gradlew -PskipAndroid test
./gradlew :app:assembleDebug
```

When the Android SDK is not installed, the pure detector tests can be run without configuring the Android module:

```bash
./gradlew -PskipAndroid test
```

On Windows use `gradlew.bat` instead of `./gradlew`.

## Repository safety rules

- Never commit game archives, extracted assets, saves, credentials or storefront cookies.
- Test detectors with synthetic directory structures and minimal generated archives.
- Compatibility recipes must be declarative, versioned, hash-bound and reversible.
- A recipe may describe changes to a user's working copy, but may not redistribute copyrighted game content.

## Licensing status

The project-wide source license is intentionally not chosen yet. Until a license file is added, normal copyright restrictions apply. Every integrated runtime must be tracked in [third_party/components.toml](third_party/components.toml) before its code or binaries enter the repository.
