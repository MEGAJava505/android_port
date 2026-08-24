# Delivery roadmap

This tracker mirrors the full plan in `deep-research-report.md`; it does not replace or reduce that plan.

## 0. Repository and reproducible build

- [x] Initialize Git repository and Gradle Wrapper with a pinned distribution checksum.
- [x] Add CI definitions for JVM tests and Android debug assembly.
- [x] Start a machine-readable third-party component registry.
- [ ] Choose the project-wide source license before accepting outside contributions.

## 1. Import, library and passive detection

- [x] Select a folder through Storage Access Framework.
- [x] Select and index a standalone game file through Storage Access Framework.
- [x] Select and index ZIP central-directory metadata without extracting game code.
- [x] Reject traversal and bound path depth, file count and declared archive size.
- [x] Persist imported game metadata and URI access locally.
- [x] Detect the initial engine families with synthetic tests.
- [x] Copy a selected game into fingerprint-versioned managed storage with transactional cleanup.
- [x] Add 7z and tar import with the same safety limits (including gzip, bzip2 and XZ-compressed TAR).
- [x] Parse PE headers without executing the file.
- [x] Build versioned content fingerprints.

## 2. Runtime and adapter contracts

- [x] Model ordered runtime candidates and declarative adapter operations.
- [x] Freeze runtime manifest and compatibility recipe schemas version 1.
- [x] Define Binder/AIDL session and diagnostic contracts (Android compilation remains in CI).
- [x] Validate signed runtime and compatibility manifests against a pinned/revocable trust store.
- [x] Select a verified runtime route using manifest, ABI, Android API and native page-size constraints (the game card now displays the selected route or bounded rejection reasons).
- [x] Implement transactional adapter application and rollback in the core store.
- [x] Import bounded signed recipe packages through SAF, retain immutable trusted versions, and connect fingerprint matches to runtime routes and launch IPC.

## 3. Specialized runtimes

- [ ] Isolated HTML5 / RPG Maker MV/MZ runner (offline launch, RPG Maker input, session diagnostics, bounded Web storage snapshots, and user export/restore UI implemented; device validation pending).
- [ ] LÖVE and EasyRPG modules as modularity proofs (external LÖVE handoff now packages prepared folders/archives; bounded RPG Maker RTP diagnostics are implemented, while EasyRPG's Android app exposes no external game-file intent and bundled/native integration remains pending).
- [ ] Versioned Ren'Py runtime channels (bounded metadata probe selects a concrete major-version candidate without bundling Ren'Py; channel packages and launch adapter remain pending).
- [ ] MKXP runtime for RPG Maker XP/VX/VX Ace (source-built engine, Binder/VFS, SDL lifecycle callbacks, bounded atomic saves, bundled-RTP lookup, explicit script transcoding and both ABI gates are implemented; deterministic RGSS1/2/3 plus strict-shim tests compile and cover input/pause-resume/RTP/font/encoding/audio, and an exact LonaRPG 0.8.8.3.2 recipe is host-verified; physical-device and real-game runs remain).
- [ ] Later: Ruffle, KiriKiri and compatible Godot runners.

## 4. Windows fallback

- [x] Record exact Winlator/Box64/Wine source baselines and licenses; keep Winlator reference-only, and source-build/package/verify the Android ARM64 Box64 executable.
- [x] Source-build and completely inventory the headless Wine x86_64/Bionic userspace with pinned llvm-mingw, exact licenses, complete hashes, PE/ELF ABI checks and 16 KiB alignment.
- [x] Deterministically package and atomically provision the signed Wine data artifact with complete post-extraction verification and rollback.
- [ ] Isolated Wine prefixes and Box64/32 profiles (the fixed x86_64 `cmd.exe` gate uses production Binder lifecycle, content-provider materialization, cross-process bundle locking and full execution-time verification; bounded per-game workspaces, persistent build-scoped prefixes, a fixed launch plan and capability-gated supervisor are implemented, while Android execution, normal profile selection and 32-bit guest support remain disabled).
- [ ] DXVK, WineD3D and VKD3D bundles with device constraints (the exact x86_64 Vortek guest ICD, full ARM64 system-Vulkan host and deterministic DXVK 2.6.1 x64 D3D9/10/11/DXGI DLLs are source-built and strictly verified; a bounded same-UID diagnostic listener and direct-ICD Box64 fixture are packaged, but on-device context evidence, the X/AHardwareBuffer presenter, DXVK frame and audio/input gates remain).
- [ ] Adreno and Mali test matrix.

## 5. Shared player services

- [ ] Touch mouse and configurable keyboard/gamepad overlay (shared profile v1 and initial Web/RPG Maker controls implemented; editor and other runtime adapters pending).
- [ ] Save discovery, snapshots, export and restore (bounded core snapshot/verify/restore and portable archive, Web storage SAF flow, and MKXP active persistence plus SAF round-trip are implemented; device validation and other non-Web adapters remain pending).
- [ ] Update game files without losing profiles or saves (stable game identity on source rescan implemented; profile/save migration UI pending).
- [ ] Privacy-safe diagnostics and local compatibility reports (Web runtime session journal, last-run summary, and bounded SAF compatibility report export implemented; shared report storage remains pending).
- [ ] Runtime updater, signatures and rollback (signed artifact installation, bounded package container, SAF package/catalog import, atomic trusted-catalog storage, catalog-bound HTTPS download/install, and non-destructive version rollback UI implemented; release trust root, background update discovery, artifact removal and automatic failure rollback remain pending).

## 6. Optional later work

- [ ] Desktop companion and Sunshine/Moonlight fallback.
- [ ] Shared compatibility reports and presets, opt-in only.
- [ ] Additional game-specific adapters based on reproducible failures.
