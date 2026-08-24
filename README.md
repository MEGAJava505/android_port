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
- bounded passive scanning of plain RGSS Ruby scripts for Win32API, native DLL and external-process dependencies, with MKXP-adapter and Wine fallback routing;
- validated runtime manifest and compatibility recipe schemas v1;
- bounded signed runtime-package import through SAF, with a verified installed-runtime list;
- signed runtime catalogs, catalog-bound HTTPS downloads and non-destructive runtime-version rollback pins;
- per-game runtime-route status using installed manifests, device ABI/API and native page size;
- strict Android APK/service discovery that keeps a stored artifact non-runnable until the exact verified APK is installed and its explicit Binder service is available;
- a reusable `runtime-ipc` SDK with the Binder/AIDL contract, live capability probe, bounded session lifecycle and read-only managed-game `content://` boundary;
- signed, fingerprint-bound compatibility-recipe packages with atomic version storage, exact rollback UI and per-launch declarative overlays;
- bounded Binder `probe -> create -> prepare -> launch` orchestration with validated descriptors, callbacks and content grants;
- an initial offline, per-game-profile WebView runner for HTML5 and RPG Maker MV/MZ, exposed through built-in Binder services as an in-app smoke target;
- a source-built mkxp-z/Ruby/SDL runtime for RPG Maker XP/VX/VX Ace with local bundled-RTP resolution, explicit script transcoding, persistent fingerprint-scoped saves and SAF export/restore;
- deterministic public-domain RGSS1/2/3 fixtures and an Android instrumentation gate covering Binder launch, RTP/image/font/encoding/audio paths, injected RGSS input, pause/resume, rendered frames, terminal lifecycle and save restoration;
- an APK-authenticated, exact-fingerprint LonaRPG 0.8.8.3.2 recipe with audited strict Win32API/KGL2/Bitmap shims, explicit save mappings and Wine fallback;
  - a deliberately dormant Windows fallback with source-built ARM64 Box64, fully inventoried headless Wine 11.0, deterministic activation, isolated workspaces/prefixes and a closed process supervisor; the graphics profile now also has a verified x86_64 Vortek ICD, full ARM64 Vortek host binary, deterministic DXVK 2.6.1 x64 DLLs, a combined Surface/system-Vulkan device gate, a same-UID single-client diagnostic Vortek listener and a packaged direct-ICD context fixture executed through Box64, while on-device context evidence, X/AHardwareBuffer presentation, a DXVK frame, audio/input and Android execution evidence remain pending;
- an optional external LÖVE handoff for user-owned `.love` files and prepared LÖVE folders/archives when `org.love2d.android` is installed;
- JVM unit tests using synthetic game structures only.

Independent primary and backup release public keys are pinned; packages with unknown or revoked keys are rejected. No external native runtime APK is bundled. The built-in Web and MKXP Binder targets are runnable inside the debug APK. Box64 remains unreachable to normal routing behind a fail-closed Wine service. The verified Wine bundle and its deterministic inner archive are ignored local artifacts; the launcher can activate the latter only after an outer `.aprt` signature and exact built-in-service contract pass. Connected-device validation is still pending because the current development environment has no device/emulator. See [the MKXP device gate](runtime-mkxp/docs/DEVICE_SMOKE_TEST.md), [the LonaRPG compatibility note](runtime-mkxp/docs/LONARPG_COMPATIBILITY.md), [the Windows fallback baseline](runtime-wine/docs/BASELINE.md), [the graphics profile baseline](runtime-wine/docs/GRAPHICS_PROFILE_BASELINE.md), and [deep-research-report.md](deep-research-report.md) for the full plan.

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

The full APK build also requires the ignored, locally verified native staging artifacts. Build and verify Box64 with `tools/build_box64_android.py` / `tools/verify_box64_android.py`, and the Vortek guest/host with their corresponding `tools/build_vortek_*_android.py` / `tools/verify_vortek_*_android.py` pairs; Gradle fails closed on missing or different provenance and digests. The much larger Wine userspace is built and verified separately inside Linux/WSL with `tools/build_wine_android.py` and `tools/verify_wine_android.py`, then converted to the deterministic inner data artifact with `tools/package_wine_bundle.py`. The Vortek guest ICD and project-owned context fixture are embedded only for the opt-in diagnostic gate; the DXVK DLLs remain staged, and none of these components is routed as a normal runnable game profile yet.

## Repository safety rules

- Never commit game archives, extracted assets, saves, credentials or storefront cookies.
- Test detectors with synthetic directory structures and minimal generated archives.
- Compatibility recipes must be declarative, versioned, hash-bound and reversible.
- A recipe may describe changes to a user's working copy, but may not redistribute copyrighted game content.

## Licensing status

The project-wide source license is intentionally not chosen yet. Until a license file is added, normal copyright restrictions apply. Every integrated runtime must be tracked in [third_party/components.toml](third_party/components.toml) before its code or binaries enter the repository.
