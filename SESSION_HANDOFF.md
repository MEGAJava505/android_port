# Android Port — Session Handoff

_Last reconstructed from the long Codex rollout session on 2026-08-08._

## Purpose of this file

This file is a compact handoff from the previous long-running Codex session. It is meant to let a **new Codex session continue the same project without replaying the entire old chat history**.

Do **not** treat this file as a replacement for the repository or for the project's main planning documents. The current worktree is the source of truth for code. This file carries historical decisions, user intent, implementation context, known constraints, and the exact continuation point.

The previous session was very large. The intended workflow for the new session is:

1. Read this file.
2. Read `progress.md`.
3. Read `deep-research-report.md`.
4. Inspect `git status`, `git diff`, recent commits, and the files named below.
5. Reconcile this handoff with the current repository state.
6. Continue the active project goal instead of restarting research or architecture from zero.

---

## Canonical project documents

### `deep-research-report.md` — master plan

Path:

`E:\Projects\Antigravity Projects\andoroid launcher\deep-research-report.md`

This is the **master research, architecture, and implementation plan** for Android Port.

Important rule from the user:

- do not replace the full plan with a shorter new plan;
- do not rewrite the whole document after every implementation step;
- only make targeted corrections or add factual checkpoints when the actual state changes;
- keep following the full scope of the document, even if a given turn only implements one layer.

The project originally started by discussing this report before the active `/goal` was created. The report defines the intended system as a multi-runtime Android launcher rather than a magical universal converter.

The architectural direction is:

`import user-owned PC game -> passive detection/fingerprint -> specialized runtime if possible -> compatibility recipe/adapter when needed -> Wine/Box64 fallback -> streaming as last fallback`

The project is **not** intended to distribute games, scrape game sites, bypass DRM, or bundle proprietary game/runtime resources without permission.

### `progress.md` — live state tracker

Path:

`E:\Projects\Antigravity Projects\andoroid launcher\progress.md`

This file was explicitly requested by the user and was created at the end of the old session in UTF-8.

At creation it recorded:

- overall project readiness: about **33%**;
- remaining work: about **67%**;
- per-area readiness;
- completed blocks;
- current block;
- prioritized backlog;
- latest successful checks;
- separate LonaRPG and Mad Island status;
- a rule to update the file after every substantial implementation.

**The next agent must keep `progress.md` updated.**

Do not mechanically change percentages after every small patch. Change them only when the amount of finished product actually changes.

The release trust/signing block and the source-built Android MKXP engine block have since been completed. The authoritative current gate is physical-device RGSS1/2/3 validation, followed by runtime-behavior fixes and LonaRPG compatibility work. See `progress.md` and the latest `DEVELOPMENT_LOG.md` entry.

### Relationship among the three docs

Use them for different purposes:

- `deep-research-report.md` = full target architecture and long-term plan.
- `progress.md` = current factual state, percentages, backlog, verification status.
- `SESSION_HANDOFF.md` = historical context, decisions, implementation continuity, and what the previous conversation established.

Do not duplicate the whole `deep-research-report.md` into the other files.

---

## Active goal

The original active goal was created after the user made the GitHub repository and can be summarized as:

> Continue building the Android Port project in `MEGAJava505/android_port`, taking into account the previous discussion and `deep-research-report.md`; change the plan only where necessary and then follow it until the real project goal is reached.

The goal is persistent and deliberately broad. Do not redefine success as "the launcher UI builds" or "one engine works".

The real end state is an Android launcher/runtime system that can take user-owned PC indie games, determine how they should be run, and provide a usable Android experience with appropriate runtime, input, saves, diagnostics, and compatibility handling.

Recommended new `/goal` text:

```text
Continue implementing Android Port toward the full goal defined in deep-research-report.md. Treat the current repository as source of truth, read SESSION_HANDOFF.md and progress.md first, preserve the existing architecture and user changes, update progress.md after substantial work, and continue from the highest-priority unfinished block. Do not narrow the project to a smaller goal. Do not commit or push unless I explicitly ask.
```

---

## Repository and environment

Repository remote:

`https://github.com/MEGAJava505/android_port.git`

Local working directory:

`E:\Projects\Antigravity Projects\andoroid launcher`

Branch during the old session:

`main`

Local Android SDK discovered/installed during the session:

`C:\Users\megaj\AppData\Local\Android\Sdk`

A local `local.properties` was created and is intentionally ignored by Git.

Known installed SDK pieces at the time:

- Android Platform 36
- Build Tools 36.0.0
- platform-tools

No physical Android device or emulator was connected at the last verified checkpoint.

---

## User workflow rules

These are important project-specific instructions accumulated during the previous conversation.

1. **Do not commit or push unless the user explicitly asks.**
2. The worktree may already contain user changes or old uncommitted Codex work. Do not discard them.
3. Never use destructive Git operations such as `git reset --hard` or blindly restore files.
4. If unrelated dirty files exist, leave them alone.
5. Use the current repository state as authoritative. This handoff may become stale after new work.
6. Keep the full scope from `deep-research-report.md`; do not quietly substitute an easier smaller project.
7. Update `progress.md` after meaningful implementations.
8. Do not claim an engine/runtime is implemented just because interfaces, metadata probes, routing, or package formats exist.
9. A runtime is not truly "done" until it can actually launch the relevant game path on Android and is tested accordingly.
10. Do not bundle user games, proprietary RTP/game data, secrets, private signing keys, or DRM bypass logic into the repository.
11. Release signing must remain fail-closed. Do not "fix" empty trust roots by accepting arbitrary or unsigned packages.

---

## High-level architecture already established

The project has converged on the following model.

### Launcher layer

The Android launcher owns:

- SAF import;
- safe indexing;
- persistent library metadata;
- game fingerprints;
- engine detection;
- runtime selection;
- trusted runtime/recipe installation;
- runtime service discovery;
- launch orchestration;
- diagnostics;
- saves;
- compatibility profiles;
- input profiles.

### Runtime selection

Runtime routing is not simply "engine name -> binary".

Selection can depend on:

- detected engine;
- game architecture;
- game fingerprint/build;
- runtime version;
- Android ABI/API;
- memory page-size constraints;
- capability probe results;
- compatibility recipe requirements;
- user runtime preference;
- installed runtime version/pin.

### Runtime boundary

External executable runtimes use an Android Binder boundary.

The launch flow evolved to:

`bind -> descriptor verification -> live probe -> createSession -> prepare -> launch`

The live probe exists so a runtime can reject a specific game/build before a session is created.

### Game files boundary

External runtimes should not receive private absolute launcher paths.

A read-only `content://` boundary is used, including bounded directory enumeration through the shared runtime IPC contract.

### Compatibility layer

Game-specific compatibility must be:

- explicit;
- fingerprint-bound;
- signed/trusted;
- reversible/rollback-capable;
- version constrained when appropriate.

Do not create a broad "magic patch" for a game family when the evidence applies only to one build.

---

## Implemented foundation

The old session implemented or verified the following major areas.

### Import and safe indexing

Implemented:

- folder selection via Android Storage Access Framework;
- individual file/archive import paths;
- ZIP/7z/TAR support;
- bounded passive indexing;
- path traversal protection;
- path depth/file-count/declared-size limits;
- no execution of imported game code during detection;
- managed copies for imported game payloads.

### Detection and identity

Implemented:

- engine detection for major initial families including Ren'Py, RPG Maker, HTML5, LÖVE, Godot, Unity, GameMaker, Unreal, and generic Windows PE layouts;
- PE parsing;
- stable/versioned fingerprints for concrete builds;
- Ren'Py metadata probing;
- RPG Maker RGSS/RTP probing;
- passive RGSS Ruby dependency inspection.

The RGSS native dependency probe searches bounded text for evidence such as:

- `Win32API`;
- referenced `.dll` files;
- `IO.popen`;
- `Process.spawn`;
- `system`.

It does not execute game scripts.

Relevant file:

`core/detection/src/main/kotlin/io/github/megajava505/androidport/detection/RpgMakerNativeDependencyProbe.kt`

Integration was added around:

`app/src/main/kotlin/io/github/megajava505/androidport/AndroidGameIndexer.kt`

### Runtime trust/packages/catalog

Implemented infrastructure includes:

- runtime manifest contracts;
- canonical signed representations;
- trusted signing key model;
- signature verification;
- bounded runtime package `.aprt`;
- runtime package installer;
- signed runtime catalogs;
- SAF catalog import;
- trusted catalog storage;
- catalog-bound HTTPS download;
- package hash/size/runtime ID/version validation;
- no redirect behavior in the bounded download path;
- version selection/pins;
- non-destructive rollback to compatible installed versions.

Relevant trust code includes:

`core/trust/src/main/kotlin/io/github/megajava505/androidport/trust/ManifestTrustStore.kt`

`core/trust/src/main/kotlin/io/github/megajava505/androidport/trust/ManifestCanonicalizer.kt`

`core/trust/src/main/kotlin/io/github/megajava505/androidport/trust/SignedManifestVerifier.kt`

Important: the **release trust roots are intentionally still empty**. Unknown release packages should fail closed.

Known root objects referenced by the code/session include:

- `RuntimeReleaseTrustRoots.keys`
- `CompatibilityRecipeTrustRoots.keys`

The next development block should make real release key handling possible without ever committing private signing keys.

### Runtime discovery and executable status

The launcher no longer treats every verified artifact as automatically runnable.

Runtime APK/service discovery verifies conditions such as:

- artifact is the expected APK type;
- package identity;
- exact declared entry service;
- installed base APK identity/hash;
- split APK rejection where unsupported;
- service enabled/exported/protocol requirements;
- runtime descriptor identity/version.

Relevant file:

`app/src/main/kotlin/io/github/megajava505/androidport/RuntimeServiceDiscovery.kt`

### Binder runtime launch

Implemented launch orchestration includes:

- explicit service bind;
- descriptor validation;
- live capability probe;
- `createSession`;
- bounded prepare timeout;
- bounded launch timeout;
- state validation;
- diagnostics callbacks;
- save-location callbacks;
- URI permission cleanup;
- unbind/session cleanup.

Relevant files:

`app/src/main/kotlin/io/github/megajava505/androidport/RuntimeSessionLauncher.kt`

`core/runtime-api/src/main/kotlin/io/github/megajava505/androidport/runtimeapi/RuntimeSessionContract.kt`

### Shared runtime SDK / IPC

The wire format was moved out of the app into the reusable Android module `runtime-ipc`.

Relevant files:

`runtime-ipc/src/main/kotlin/io/github/megajava505/androidport/runtimeipc/RuntimeBundleCodec.kt`

`runtime-ipc/src/main/kotlin/io/github/megajava505/androidport/runtimeipc/RuntimeGameContentContract.kt`

The built-in MKXP module reuses this contract. Future Ren'Py, EasyRPG, LÖVE, and Wine runtime APKs should do the same rather than inventing duplicate serialization.

### Read-only game content provider

Implemented:

- `content://` game root;
- bounded directory enumeration;
- pagination;
- file name/size/MIME metadata;
- ordinary file access;
- traversal protection;
- symlink filtering/blocking;
- read-only behavior;
- no exposure of absolute private storage path.

Relevant file:

`app/src/main/kotlin/io/github/megajava505/androidport/GameContentProvider.kt`

### Built-in Web runtime

HTML5 and RPG Maker MV/MZ have an actual built-in WebView execution path.

The Web runtime was moved behind the same Binder model and runs in a dedicated `:web_runtime` process.

Implemented behavior includes:

- `CREATED -> PREPARING -> READY -> RUNNING -> STOPPING -> STOPPED`;
- error transition to `FAILED`;
- stop-before-Activity-attach race handling;
- content-root checks;
- save-location reporting;
- session cleanup;
- WebView lifecycle coordination.

Relevant files:

`app/src/main/kotlin/io/github/megajava505/androidport/BuiltinWebRuntimeService.kt`

`app/src/main/kotlin/io/github/megajava505/androidport/WebRuntimeActivity.kt`

`docs/runtime-ipc.md`

This code compiled and assembled, but a real device smoke test was still missing.

### LÖVE

There is an external LÖVE handoff path and packaging/version handling for `.love`/prepared content.

Do not confuse that with a fully embedded first-party LÖVE runtime. An embedded runtime is still future work.

### Saves/diagnostics

The project has already built meaningful support for:

- runtime diagnostics;
- save-location reporting;
- Web save handling/export/import pieces;
- compatibility report generation.

Cross-runtime save support is not complete. MKXP/Ren'Py/Unity/Wine save discovery, snapshot/export/import, fingerprint validation, and hardening are still future work.

---

## Compatibility recipe layer — most recent major implementation

The last large functional layer before `progress.md` was the signed compatibility recipe system.

Relevant files:

`core/trust/src/main/kotlin/io/github/megajava505/androidport/trust/CompatibilityRecipePackage.kt`

`core/trust/src/test/kotlin/io/github/megajava505/androidport/trust/CompatibilityRecipePackageTest.kt`

`app/src/main/kotlin/io/github/megajava505/androidport/CompatibilityRecipeManager.kt`

Existing adapter-related code that should be reused:

`core/adapter/src/main/kotlin/io/github/megajava505/androidport/adapter/CompatibilityOverlay.kt`

`core/adapter/src/main/kotlin/io/github/megajava505/androidport/adapter/CompatibilityOverlayCodec.kt`

`core/adapter/src/main/kotlin/io/github/megajava505/androidport/adapter/TransactionalAdapterStore.kt`

`core/detection/src/main/kotlin/io/github/megajava505/androidport/detection/CompatibilityRecipe.kt`

Implemented recipe behavior:

- bounded ZIP recipe package;
- package contains the expected recipe payload rather than arbitrary files;
- mandatory recipe signature;
- fingerprint-bound matching;
- trusted atomic storage;
- multiple versions;
- active pointer;
- rollback by digest;
- SAF import;
- UI state for import/rejection/rollback;
- recipe participates in runtime route planning;
- runtime version constraints such as `>=1.5.0 <2.0.0`.

Launch-time overlay was also connected to IPC.

The runtime launch/probe path can carry or validate information such as:

- recipe ID;
- recipe digest;
- disabled plugin paths;
- save paths;
- runtime options;
- launch arguments.

A runtime-required recipe should only be accepted when probe/launch/overlay identity remains consistent.

This system exists to support targeted game compatibility without silently mutating arbitrary game content.

---

## Game-specific research already done

### LonaRPG

Local research source used during the old session:

`D:\game\Wander`

LonaRPG was identified as:

- RPG Maker VX Ace;
- RGSS3;
- `Game.ini` references `System\RGSS301.dll`;
- `RTP=` was observed empty in the inspected build.

Important script evidence included:

- direct `Win32API` use;
- calls involving `user32` and `gdi32`;
- reference to `BitmapChanger_Optimization.dll`;
- fullscreen/desktop-oriented Win32 behavior.

Conclusion:

A naive "just run it with MKXP" assumption is unsafe.

Target path:

1. Device-test the source-built Android MKXP runtime with clean RGSS1/2/3 games.
2. Reinspect the exact LonaRPG fingerprint/build.
3. Determine which Win32 API calls can be safely shimmed.
4. Determine whether fullscreen/desktop scripts can be disabled by a fingerprint-bound recipe.
5. Determine whether `BitmapChanger_Optimization.dll` is required or can be bypassed safely.
6. Define real save paths.
7. Test on ARM64 Android.
8. Keep Wine fallback for unsupported native behavior.

The current `progress.md` estimate is higher now that the source-built mkxp-z/RGSS runtime exists, but LonaRPG itself is not proven until its Win32/native compatibility issues and a device test are resolved.

### Mad Island

The inspected build was identified as:

- Unity x64 Windows build;
- BepInEx/Doorstop components present.

Conclusion:

The realistic path without source code is Wine/Box64, not an HTML/RGSS runtime.

Target path:

1. Implement the Wine/Box64 runtime.
2. Test clean launch without BepInEx/Doorstop first.
3. Add graphics profile selection such as DXVK/WineD3D where appropriate.
4. Add virtual mouse/keyboard/gamepad mapping.
5. Locate and integrate save paths.
6. Add memory/FPS/resolution profile limits.
7. Test stability/performance on real devices.

At the last progress checkpoint Mad Island was estimated around **10–15%**.

### EasyRPG conclusion for these games

The inspected game set did not contain the expected RPG Maker 2000/2003 markers such as `RPG_RT.exe`.

Therefore EasyRPG is not the answer for LonaRPG or Mad Island, although an EasyRPG runtime remains useful for the broader project.

---

## Last known project readiness

`progress.md` is authoritative and should be reread because it may have changed.

At its creation:

- overall: about **33%**
- remaining: about **67%**
- launcher/import/indexing/trust/IPC foundation: **75–80%**
- HTML5 / RPG Maker MV/MZ: **65–70%**
- compatibility recipes: **65–70%**
- LonaRPG / MKXP: **20–25%**
- Mad Island / Wine: **10–15%**
- touch control: **15–20%**
- release readiness: **10–15%**

These are engineering estimates, not counts of checked boxes.

Do not report the project as 75–80% complete just because the infrastructure is mature. The expensive remaining work is the actual runtime execution and device validation.

---

## Exact continuation point

The release trust model/signing utilities and the source-built MKXP engine milestone are complete. The current Android library includes a Binder service, read-only content materialization, SDL Activity lifecycle, pinned mkxp-z 2.4.2, Ruby MRI 3.1.7 plus required static extensions, and the full reviewed image/audio/font/encoding dependency graph for `arm64-v8a` and `x86_64`. `EngineAdapter::Run` calls the real `SDL_main`, applies a typed recipe-options overlay through a fail-closed downstream config hook, and final ELF verification requires engine/RGSS/Ruby-extension symbols and 16 KiB alignment. Cleanup waits for SDL's joined native thread, and a process-wide launch gate prevents concurrent MKXP loops.

### 1. Physical-device MKXP acceptance

Connect a supported Android device and run legally supplied minimal RGSS1, RGSS2, and RGSS3 games through the real launcher → Binder → SDL → mkxp-z path. Capture bounded diagnostics and verify rendering, audio, keyboard/touch/controller input, pause/resume, stop/restart, save paths, RTP lookup, and clean error propagation. Do not claim game compatibility from build/link checks alone.

### 2. Runtime behavior and diagnostics

Fix issues found by the device matrix, then complete RTP/options/diagnostics behavior without redistributing proprietary RTP content. Preserve the existing fail-closed request bounds, runtime isolation, and source/license provenance contracts.

### 3. LonaRPG recipe after device-proven MKXP

Do not build a generic Lona hack before a runnable MKXP foundation exists.

Use the exact game fingerprint and known Win32/native evidence to create a reversible trusted recipe.

### 4. Wine/Box64

Major later block:

- ARM64 Wine;
- x86/x64 guest execution via appropriate translation layer such as Box64/Box86 or another selected architecture;
- per-game Wine prefixes;
- DXVK/WineD3D/VKD3D decisions as needed;
- graphics/audio/input bridges;
- 4K/16K page-size handling;
- Binder service;
- per-game profiles;
- diagnostics and saves.

This is the key route for Unity/Windows-only games such as Mad Island.

---

## Remaining large backlog

Use `progress.md` for the current exact backlog. Broadly, remaining work includes:

- device validation and behavioral hardening of the real MKXP runtime;
- LonaRPG compatibility recipe and device test;
- Wine/Box64 runtime;
- Mad Island profile;
- stronger universal touch controls:
  - D-pad;
  - virtual mouse;
  - left/right click;
  - wheel;
  - screen keyboard;
  - gamepad mapping;
  - profile editor;
  - profile import/export;
- complete saves for MKXP/Ren'Py/Unity/Wine;
- embedded/versioned Ren'Py runtime channels;
- built-in EasyRPG;
- built-in LÖVE;
- possible later Ruffle/KiriKiri/Godot runners;
- runtime removal/cleanup and migrations;
- device/performance/security matrix;
- release CI/signing;
- project source license;
- third-party license audit;
- privacy docs;
- runtime authoring docs;
- recipe authoring docs.

---

## Verification state at the last major checkpoint

The latest native-engine checkpoint additionally reports these checks as successful:

```powershell
.\gradlew.bat test --no-daemon
.\gradlew.bat :core:trust:test --no-daemon
.\gradlew.bat :core:runtime-api:test --no-daemon
.\gradlew.bat :runtime-ipc:assembleDebug --no-daemon
.\gradlew.bat :app:compileDebugKotlin --no-daemon
.\gradlew.bat :app:lintDebug --no-daemon
.\gradlew.bat :app:assembleDebug --no-daemon
python3 tools/verify_ruby_android.py --readelf <llvm-readelf> --nm <llvm-nm>
python3 tools/verify_libiconv_android.py --readelf <llvm-readelf> --nm <llvm-nm>
python3 tools/verify_mkxp_native.py --readelf <llvm-readelf>
```

Earlier checkpoints also performed:

- XML parsing;
- `git diff --check`;
- manifest inspection;
- APK assembly.

No physical Android device was connected, so successful Gradle checks are **not** proof that Binder/WebView/runtime behavior works end-to-end on a real phone.

When resuming, first inspect whether newer unverified changes exist after these checks.

---

## Known limitations that must remain explicit

At the current checkpoint:

- physical device smoke test was still missing;
- the real MKXP runtime builds and links for both ABIs, but no physical-device RGSS run has been demonstrated;
- real Wine/Box64 runtime did not yet exist;
- embedded Ren'Py/EasyRPG/LÖVE runtimes were not all implemented;
- release trust roots, revocation, and local signing tools exist; private release keys remain intentionally outside the repository;
- project-wide source license had not been chosen;
- external native/runtime components require license review;
- broad release/device security testing was incomplete.

Do not let README/UI wording overstate any of these.

---

## Files to inspect first in a new Codex session

Read these in roughly this order:

```text
SESSION_HANDOFF.md
progress.md
deep-research-report.md
README.md
docs/roadmap.md
docs/runtime-ipc.md
```

Then inspect current Git state:

```powershell
git status --short
git diff --stat
git diff
git log --oneline -20
```

Then inspect current implementations around the next block, using `rg` to locate exact paths:

```text
RuntimeReleaseTrustRoots
CompatibilityRecipeTrustRoots
ManifestTrustStore
ManifestCanonicalizer
SignedManifestVerifier
CompatibilityRecipePackage
CompatibilityRecipeManager
RuntimeArtifactPackageInstaller
RuntimePackageManager
RuntimeCatalogManager
```

For runtime continuity also inspect:

```text
RuntimeSessionContract.kt
RuntimeBundleCodec.kt
RuntimeGameContentContract.kt
RuntimeServiceDiscovery.kt
RuntimeSessionLauncher.kt
GameContentProvider.kt
BuiltinWebRuntimeService.kt
WebRuntimeActivity.kt
RpgMakerNativeDependencyProbe.kt
AndroidGameIndexer.kt
```

Do not assume the paths in this handoff are exact forever. Search by symbol/file name if necessary.

---

## Things the new session should not redo

Avoid spending tokens repeating work already established unless current code contradicts it.

Do not restart from questions like:

- "Should this be a universal Android porting tool or a launcher?"
- "Should we use specialized runtimes or Wine?"
- "Does LonaRPG use RGSS?"
- "Could EasyRPG run Mad Island?"
- "Should runtime packages be signed?"
- "Should compatibility fixes be fingerprint-bound?"
- "Should external runtimes receive absolute private paths?"

Those decisions were already made.

Re-evaluate them only if repository evidence or a concrete implementation blocker proves the assumptions wrong.

---

## First-turn continuation procedure

A new Codex session should do this before implementing new code:

1. Read `SESSION_HANDOFF.md` completely.
2. Read `progress.md` completely.
3. Read `deep-research-report.md` enough to restore the full target and current roadmap; ideally read it fully because it is the master plan.
4. Run `git status`, `git diff`, and `git log`.
5. Confirm whether `progress.md` and the compatibility-recipe layer are still uncommitted.
6. Verify the last successful build/test claims against the current worktree if changes occurred after those checks.
7. Inspect current release trust root implementation.
8. Update the plan for the release trust/signing block.
9. Implement the next concrete slice end-to-end.
10. Run relevant tests/build/static checks.
11. Update `progress.md`.
12. Add only a targeted factual update to `deep-research-report.md` if the implementation materially changes the factual checkpoint.
13. Do not commit or push without explicit user instruction.

---

## Current MKXP save/lifecycle checkpoint — 2026-08-10

The built-in MKXP runtime now preserves RGSS saves outside its ephemeral materialized game tree. `MkxpSavePersistence.kt` restores generation-specific root save slots plus `Save`, or exact trusted recipe paths, from `filesDir/mkxp-saves/active/<gameId>/<fingerprintBuildId>` before `READY`. After SDL joins, it publishes only that bounded subset through staging/backup replacement. Traversal, symlinks, case collisions, special files and configured file/count/size/depth overruns fail closed. Unit tests also prove build isolation, deletion propagation, overlapping-path de-duplication and rollback to the last active namespace after a failed bounded publish.

`MkxpRuntimeService` now keeps the single-engine launch gate and session workspace until native finalization and save publication complete. Stop-before-Activity-attach receives a valid launch attachment and immediately finishes through the joined lifecycle. A non-zero native exit remains `FAILED`; a save publication error becomes `save-persist-failed` and deliberately retains `mkxp-sessions/<sessionId>` as recovery data instead of deleting the only new save copy. Service executor shutdown is deferred until all live sessions finish cleanup.

Native exit status is held as pending while the session is `STOPPING` and is exposed only in `STOPPED`/`FAILED`, as required by protocol v1. This prevents the Bundle encoder from dropping `STOPPING` and prevents the launcher from observing an invalid direct `RUNNING → STOPPED` callback sequence; `MkxpSessionLifecycleTest` covers every state.

Verified current commands:

```text
gradlew.bat :runtime-mkxp:testDebugUnitTest --no-daemon --no-configuration-cache --console=plain
gradlew.bat :runtime-mkxp:assembleDebug :app:assembleDebug --no-daemon --no-configuration-cache --console=plain
python tools/verify_mkxp_apk.py --apk app/build/outputs/apk/debug/app-debug.apk --aapt2 <aapt2> --zipalign <zipalign>
```

All passed, including both native ABIs and the 16 KiB APK packaging gate. No Android device is connected and the emulator package is absent, so the next authoritative P0 gate is still a legal RGSS1/2/3 Binder → SDL → mkxp-z device smoke test, now including save/restore, stop-before-attach, normal exit, non-zero exit, audio/render/input and lifecycle validation. Do not claim device compatibility before that evidence exists.

---

## Current launcher save-manager checkpoint — 2026-08-11

MKXP active storage is now connected to `core:saves` and Android SAF. `TransactionalSaveStore.exportSnapshot/importSnapshot` defines a bounded canonical archive carrying exact game/build identity and the verified tree digest. Import is two-phase: fully validate and publish an immutable snapshot, then transactional active restore. Tests prove round-trip, wrong-build rejection, traversal rejection, directory case-collision rejection, trailing-data rejection, and preservation of existing active data after failure.

The launcher wrapper uses `filesDir/mkxp-saves/active` plus `mkxp-saves/snapshots`. Launcher snapshot/restore and runtime prepare/persist share `mkxp-saves/.active.lock` across processes. Prepared XP/VX/VX Ace cards now expose built-in MKXP launch and `.apmksave` export/import actions; restore is rejected while that game has an active runtime session. The session map is updated on the serialized worker before a later import can run, closing the launch/import race.

Verified: `-PskipAndroid :core:saves:test`, combined `:core:saves:test :runtime-mkxp:testDebugUnitTest :app:compileDebugKotlin`, full `:app:assembleDebug`, and `verify_mkxp_apk.py` all pass. Physical SAF selection and a real RGSS save/load round-trip remain unverified until a device becomes available.

---

## Compact prompt to start the new session

After creating a new Codex session, the user can send:

```text
Read SESSION_HANDOFF.md, progress.md and deep-research-report.md first. This is a continuation of the previous long Android Port session, not a new project. Inspect the current git status/diff and repository state, reconcile them with the handoff, then continue the active goal from the highest-priority unfinished block. Keep progress.md updated after substantial work. Do not restart completed research and do not commit or push unless I explicitly ask.
```

Then set/resume the goal using the recommended goal text above.

---

## Final continuity note

The previous conversation contains much more raw history than this file. That history is intentionally not reproduced here.

The information preserved here is the part most likely to matter for engineering continuity:

- project intent;
- master-plan relationship;
- user constraints;
- architectural decisions;
- completed infrastructure;
- game-specific findings;
- trust/IPC/recipe design;
- verification state;
- current limitations;
- exact next milestone.

When this file and the repository disagree, **the repository wins**. When this file and `progress.md` disagree on current progress, **the newer `progress.md` wins**. When a short-term implementation choice appears to conflict with the full project scope, **`deep-research-report.md` remains the master plan**.

---

## Current deterministic MKXP device-gate checkpoint — 2026-08-11

`tools/create_rgss_smoke_fixtures.py` now creates three public-domain synthetic projects for RGSS1/XP, RGSS2/VX and RGSS3/VX Ace. It implements the required Ruby Marshal 4.8 subset, zlib-compresses the script, generates a deterministic PCM WAV and ZIP, emits SHA-256 metadata, and strictly self-verifies the result. The checked-in androidTest assets are regenerated with `--archives-only`; host tests prove byte-for-byte determinism and asset agreement. No RPG Maker DLL, RTP or game asset is included.

The RGSS detector now falls back from a Windows executable to `Game.ini`, then the scripts archive, because mkxp-z does not need the Windows player. A JVM test covers the no-EXE project layout.

`app/src/androidTest/.../MkxpRgssDeviceSmokeTest.kt` is a production-path connected test, not a native stub. For all three generations it materializes a bounded managed payload and uses `RuntimeSessionLauncher` to exercise `GameContentProvider -> Binder -> SDLActivity -> mkxp-z/Ruby`. It checks a green first-run frame and blue restored-run frame by screenshot, the complete terminal callback sequence and exit code 0, writable save locations, `Save01.*` publication, and save restoration from `run=1` to `run=2`. The test APK source compiles successfully. Run instructions are in `runtime-mkxp/docs/DEVICE_SMOKE_TEST.md`.

Verified commands:

```text
python -m unittest discover -s tests -v
python tools/create_rgss_smoke_fixtures.py --archives-only --verify-only --output app/src/androidTest/assets/rgss-smoke
gradlew.bat :core:detection:test --no-daemon --console=plain
gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain
python tools/verify_mkxp_apk.py --apk app/build/outputs/apk/debug/app-debug.apk --aapt2 <aapt2> --zipalign <zipalign>
```

`adb devices -l` is still empty and no emulator package is installed. Therefore the harness is ready but `connectedDebugAndroidTest` is unexecuted. Do not mark the RGSS device gate complete until the test runs on Android and its model/version/ABI/result are recorded.

---

## Current LonaRPG adapter checkpoint — 2026-08-11

The inspected user-owned build is `LonaRPGRUS Edition v0.8.8.3.2` (RGSS3). No proprietary content was copied. `BuiltinCompatibilityRecipeRegistry` now contains `lona-rpg-rgss3-0.8.8.3.2`, matched only by the exact SHA-256 values of `Data/Scripts.rvdata2` and `Game.ini`. It routes to `mkxp-rgss`, disables only the F1 hook script, maps 42 normal slots plus auto/doom saves and both mutable INIs, and retains `wine-safe` as fallback.

`MkxpCompatibilityModuleInstaller` recognizes only `lona-rpg-0.8.8`, installs APK-owned code into a reserved ephemeral directory, merges fixed preload/postload paths, and strips the internal selector before mkxp-z config generation. It packages pinned upstream CC0 `win32_wrap.rb` and `kgl2_wrap.rb`; local policy/extensions make Win32 handling fail closed, implement only the inspected safe user32/gdi32/keyboard/clipboard/XInput surface, dynamically route MiniFFI's early `Call` alias through the audited `call` wrappers, make the game's optional palette DLL select its Ruby fallback, and replace 32-bit Bitmap pointer tricks after script loading with mkxp-z raw-data APIs plus BGRA/RGBA conversion.

The fixture generator now emits a fourth `rgss3-compat` archive. Its connected test exercises strict rejection, allowed shims, KGL2 and Bitmap raw-data behavior through the production runtime, twice with save restoration. Six Python tests, runtime/app unit tests, Ruby syntax checks, both APK builds and the APK verifier pass. No device is connected, so the next authoritative action is still `connectedDebugAndroidTest`, followed by the real user-supplied LonaRPG run. See `runtime-mkxp/docs/LONARPG_COMPATIBILITY.md`.

The device gate has since advanced to fixture protocol v2. All four variants wait for injected Android Enter to become RGSS `Input::C`, require a real Activity `PAUSED -> RUNNING` cycle, load a generated PNG only through a safe bundled `RTP/<Game.ini logical name>` directory, render non-ASCII text, call audio, and persist `input=confirmed`. Standard `RTP1/2/3` parsing and bounded local resolution are implemented. The previously dead launch encoding now reaches an exact-pattern generated mkxp-z MRI patch through `ANDROID_PORT_RGSS_ENCODING`; RGSS1 exercises Windows-1252 and RGSS2/3 UTF-8. Eight Python tests, runtime tests, both ABI builds and native/APK verifiers pass. The connected suite itself still requires hardware.

---

## Current Windows fallback checkpoint — 2026-08-12

The first fail-closed Windows-fallback layer is now present. `third_party/components.toml` pins Winlator 11.1.0 at `6b829aaea5ba5b264364c7cc060c3a7b2ac83771` as reference-only, Box64 0.4.5-1 at `e99ca51299ec897e6a96da6d00983d90406a836f`, and the dereferenced Wine 11.0 commit at `db11d0fe6a169c457e23d007e20404643d067aa8`. All three source checkouts and declared license files were acquired and verified in ignored `third_party/src/`; no Winlator component bundle was imported.

`tools/build_box64_android.py` reproducibly exports and builds the exact Box64 tree for Android ARM64 with NDK r28c/API 29. An exact-pattern out-of-tree adaptation replaces two upstream POSIX-only Git-head generator commands without modifying the checkout. `tools/verify_box64_android.py` verifies revision/license/NDK/digest, ELF64 AArch64, PIE, allowed dependencies, stripped state and 16 KiB program-header alignment. The current staged executable SHA-256 is `5ee4fff757594233670a7e2ac341f93ee2c4874bc6d711f365ee876c3e2f5428`.

The new `runtime-wine` Android module packages those exact bytes as extracted `arm64-v8a/libbox64.so`, includes the exact Box64 MIT notice, exposes a non-exported Binder service in `:wine_runtime`, verifies the installed executable digest, and strictly validates a future complete `bundle.inventory`. It is deliberately not registered in `BuiltinRuntimeRegistry` and always returns `runtime-scaffold-only`. Do not claim Windows execution: there is no built Wine userspace, rootfs, X/display, graphics, audio, input, prefix manager, saves or process supervisor, and Box64 has not run on a device.

Verified at this checkpoint: 2/2 Python build-adaptation tests; 7 inventory and 3 packaged-verifier JVM tests; full clean Box64 source build; native ELF verifier; `gradlew.bat :runtime-wine:testDebugUnitTest :app:assembleDebug` with 128 successful tasks; exact Wine/MKXP APK checks and `zipalign -P 16`. The next host-continuable Windows task is a reproducible Wine x86_64 userspace build and per-file inventory around this Box64 artifact. In parallel, the next device action remains the four MKXP connected gates followed by the user-owned LonaRPG build.

---

## Current Wine userspace checkpoint — 2026-08-17

This section supersedes the previous statement that no Wine userspace had been built. Wine 11.0 is now source-built as a deliberately headless Android API 29 x86_64/Bionic runtime. The exact Wine Git tree is exported; the source checkout is not patched. NDK r28c compiles the Unix side with `_GNU_SOURCE` and a pre-included `strings.h`. The Android NDK Clang 19 PE frontend crashes deterministically on Wine inline assembly, so pinned llvm-mingw 20260616/LLVM 22.1.8 compiles PE DLL/EXE files. Its official archive SHA-256 is `534b92e067b22a6b4441f48ae9240a3341b17825d04d577eab0cf85c44b4deda`. Wine 11.0's stale `wineandroid.drv` does not match the current user-driver ABI and is explicitly disabled together with graphics/audio/font/media integrations.

`tools/build_wine_android.py` captures this full build contract and normalizes the output with the verified Box64 artifact. `tools/verify_wine_android.py` passed over the ignored `third_party/staged/wine-box64/android/arm64-v8a` tree: 877 files, 569,410,004 bytes, 757 PE32+ x86_64 files and 30 stripped Android ELF files, with exact hashes/licenses/pins, permitted Bionic/internal dependencies, PIE/interpreter checks and 16 KiB program-header alignment. The inventory SHA-256 is `5d045bf1b698a4fa5320175dfc042f06910d89a8da7ee3af35eee1f006a343ec`. Four focused Python tests and the full third-party manifest validator pass.

Do not claim runnable Windows games yet. The bundle is verified local staging only; it is not in the APK, not installed atomically into app-private storage, and has not executed on Android. The next host implementation is a signed/bounded bundle installer plus a headless Binder execution gate for `Box64 -> Wine -> cmd.exe`, followed by per-game prefix/process supervision. Display/graphics/audio/input and DXVK/Mesa require separate pins, licenses and device gates. The MKXP connected suite and user-owned LonaRPG run still require an Android device.

---

## Current Wine artifact/gate checkpoint — 2026-08-17

This section supersedes the preceding statements that the Wine bundle is not packaged and that no installer or process gate exists. `tools/package_wine_bundle.py` creates and streaming-verifies a deterministic inner ZIP artifact whose first entry is `bundle.inventory` and whose remaining entries exactly follow the inventory. The current ignored output is 174,360,324 bytes with SHA-256 `f95ebd2eab3442f302917eca3f55a650bfabf4034f0ef6b50df81f067fc8f448`; its unpacked payload remains 877 files / 569,410,004 bytes.

`WineBundleArchiveInstaller` performs bounded traversal-safe extraction to a new app-private staging directory, verifies the entire materialized bundle and exact source pins, applies the inventory's semantic executable modes, and atomically replaces the active bundle with rollback preservation. `WineRuntimeProvisioner` accepts it only after the generic `.aprt` layer has established trust and only when the manifest exactly targets the built-in `wine-box64` ID, service version/class, Windows-compatibility kind and ARM64 ABI. `RuntimePackageManager` now performs that activation and surfaces activation failures separately from signature failures.

The code also has a non-game headless smoke planner/executor with private HOME/WINEPREFIX/TMPDIR, bounded log capture, a 90-second timeout, forced termination and Box64-mediated `wineserver -k` cleanup. It can execute only the fixed `Box64 -> wine64 -> bundled cmd.exe -> exit /b 0` command. The app instrumentation APK contains an opt-in `WineHeadlessSmokeDeviceTest` which uses the launcher's real filesDir and runs only with `runWineHeadlessSmoke=true` after a trusted artifact has been imported. The Binder service remains fail closed; prepare can report `headless-smoke-plan-ready` but ends with `headless-device-gate-required`.

The gate now traverses the production `RuntimeSessionLauncher -> Binder -> :wine_runtime` path. Only the exact internal diagnostic probe/option/overlay contract is supported; normal Windows probes remain fail closed. The service owns one cancellable execution slot, publishes READY/RUNNING/terminal state and exit code, and releases the slot on completion, stop or destroy. Provisioning and execution share a cross-process `.bundle.lock`; prepare may reuse a status keyed by the inventory digest, but execution always performs a complete bundle recheck under the lock and holds it through wineserver cleanup.

`WinePrefixManager` provides persistent per-game/per-fingerprint namespaces with atomic identity metadata, `home/prefix/tmp/logs` directories and a non-reentrant cross-process lease. A second session for the same build is rejected; another fingerprint receives an independent prefix; corrupted metadata is never silently replaced.

`WineContentMaterializer` now atomically copies a bounded paged provider tree, rejects traversal, duplicates/case collisions, unsafe names, size races and configured limit overruns, and applies exact disabled paths. The diagnostic production Binder gate uses a strict one-file instance of it before running bundled `cmd.exe`, then deletes that ephemeral content on destroy. `WineGameWorkspaceManager` combines the general materializer with a unique session reservation and persistent prefix lease, checks that the selected entry is an x86_64 Windows GUI/console PE, and cleans failed/closed workspaces without deleting prefix state.

The host-only normal-game pipeline continues through `WineGameLaunchPlanner` and `WineGameProcessSupervisor`: the command is a shell-free fixed `Box64 -> wine64 -> selected PE` vector, inherited Wine/Box64/loader variables are sanitized, logs are bounded, interruption terminates the child, and `wineserver -k` cleanup is mandatory. Production defaults remain closed until headless Android evidence plus display/audio/input and the requested network-policy capability are all proven. Normal Wine probes are still unsupported.

Verified: 4/4 Python packaging tests; 54 runtime-wine JVM tests; app unit tests, debug APK and production Binder androidTest APK. There is still no connected Android device/emulator, so Box64, Wine, wineserver and cmd.exe have not actually run. Do not claim Windows or Mad Island support. The next evidence-producing action is the explicit ARM64 Binder gate and retained log; the next host-native block is a separately pinned/licensed/verifiable display/graphics/audio/input stack before normal routing can open.

---

## Current Wine graphics-profile checkpoint — 2026-08-17

The first normal-game graphics profile now has an exact source-only contract, separate from the stable headless bundle. The Winlator superproject's exact app, Vortek and Gladio gitlinks are recorded and checked out at `86b60043afee150b9bd3567d24abe349d8a723c4`, `ab7329c4b445a4abd9b9af91b8148e1ca41464fa` and `eaa2a8d6eda3a1a6af755370ea9fac6cf7792ac3`. DXVK 2.6.1 is pinned/acquired at `2b1a284f8453baa2bd193709b67e5183074c74ba`; alsa-lib 1.2.13 is pinned/acquired at `785fd327ada6fc1778a2bb21176cb66705eb6b33`. `tools/audit_wine_profile_sources.py` verifies manifest values, gitlinks, checkout revisions, declared licenses and the reviewed Winlator X/Vortek/AServer source boundary. No Winlator APK, rootfs, component archive or upstream binary is imported.

The initial project-owned native slice is `libwine_display_probe.so`, built only for Android `arm64-v8a` with NDK r28c. A non-exported `WineDisplayProbeActivity` supplies a real `SurfaceView`; JNI dynamically loads `libvulkan.so` and checks loader/device Vulkan 1.3, required Android surface extensions, Android surface creation, `VK_KHR_swapchain`, a graphics+present queue, surface formats and present modes. Driver-provided counts are bounded. `tools/verify_wine_display_probe.py` passed over the stripped library and enforces ELF64/AArch64, exact SONAME/JNI export, allowlisted dependencies, non-executable stack, no debug sections and 16 KiB `LOAD` alignment. The runtime AAR contains both `libbox64.so` and `libwine_display_probe.so`.

`WineDisplayProbeDeviceTest` is an explicit opt-in connected gate (`runWineDisplayProbe=true`), but has not run because no device/emulator is attached. It does not create or test an X server, Vortek IPC, a swapchain frame, DXVK, Wine, audio or input. `WineGraphicsProfileGate` makes that limitation executable: Surface/Vulkan evidence alone leaves the process supervisor's display/audio/input gates closed until session-scoped X lifecycle, DXVK D3D11 frame, Android audio and input evidence exists. Normal Wine probes/routing remain unsupported; do not claim Windows-game or Mad Island support.

Verified at that checkpoint: the then-current direct-source profile audit; third-party provenance validation; 5 focused Python audit/verifier tests; 59/59 `runtime-wine` JVM tests across 14 suites; ARM64 NDK build and AAR packaging; androidTest Kotlin compilation and test APK assembly. The 2026-08-18 checkpoint below supersedes its next-host-step description and expands the audit to direct plus DXVK submodule sources.

---

## Current Vortek/DXVK build checkpoint — 2026-08-18

The previously source-only graphics boundary now contains three independently
built and verified ignored stages. The Vortek x86_64/Bionic guest ICD is built
from `ab7329c4b445a4abd9b9af91b8148e1ca41464fa` with exact Vulkan-Headers
1.3.302, an app-provided socket, bounded CLOEXEC SCM_RIGHTS handling and no Xlib
or host-Vulkan dependency. Its artifact SHA-256 is
`4e53f284ce9600686f04ab08579071f1a0c177549023117105f1d9afd5d980c4`.

DXVK 2.6.1 plus its four exact gitlink sources are built with pinned llvm-mingw
20260616 into deterministic x64 D3D9, D3D10Core, D3D11 and DXGI PE DLLs. The
verifier checks source archives, licenses, exact imports/exports, zero PE
timestamps and security flags. This stage is not installed into a prefix.

The full Vortek Android host renderer is built from exact Winlator app commit
`86b60043afee150b9bd3567d24abe349d8a723c4`, for ARM64/API 29 with NDK r28c.
It is 284,936 bytes, SHA-256
`26d1f59951b09c6970ce2f91758f45d2f98a7fe9863dff139ba60d812107f2d4`, uses
system Vulkan only, has no adrenotools/custom-driver/libvulkan DT_NEEDED and
passes the strict provenance/license/ELF/stripping/16 KiB verifier. Linker GC is
disabled and the verifier enforces full renderer retention. Only
`WineVortekHostBridge_nativeInitializeSystemVulkan` is exported; context and
request-handler JNI stay deliberately closed because the guest-controlled
serializer/listener and window presenter are not hardened/device-tested yet.

Gradle checks the staged host manifest and SHA, packages it beside Box64, and
the opt-in `WineDisplayProbeDeviceTest` now requires both Surface/Vulkan 1.3
present capability and Vortek host system-loader initialization. The capability
gate requires that separate host result. Verified: 5 host builder/verifier unit
tests, actual host verifier, 61/61 runtime-wine JVM tests, and app androidTest
Kotlin compilation. No device/emulator is attached. Never claim Vortek context,
DXVK frame, Wine game or Mad Island execution. Next: a bounded same-UID Unix
listener/context boundary plus an Android window/AHardwareBuffer presenter,
then the first DXVK D3D11 frame; audio and input remain subsequent gates.

---

## Current Vortek diagnostic-listener checkpoint — 2026-08-18

This section supersedes the preceding statement that the host exports only a
loader probe. `libwine_vortek_host.so` now exports exactly four Android Port JNI
methods: system-Vulkan initialization and diagnostic listener start/state/stop.
The listener is not used by normal Wine routing. It accepts one client only at
an absent socket path inside the app-private package tree, checks
`SO_PEERCRED.uid == getuid()`, permits one create-context request, bounds extra
messages to 64 MiB and wakes blocked I/O with `eventfd` during teardown.

The build-only imported-source adaptation now has pinned pre-patch hashes for
`vk_context.c`, `vk_context.h` and `request_handler.c`. It handles shared-memory,
ring and thread creation failures, deep-cleans pending extra-data, caps the queue
and rejects duplicate IDs. Nested command-buffer headers/sizes/codes are checked
with aligned `memcpy` loads. This is still only a reduced diagnostic boundary;
the generated Vulkan serializer remains too broad for normal untrusted game
routing before connected fixture coverage and further review.

`WineVortekDiagnosticServer.kt` creates one short unique socket beneath
`noBackupFilesDir`, uses exact JNI-compatible callback/options shapes and closes
with the Activity. Consumer keep rules preserve those reflected names. The
opt-in display test now requires listener state `LISTENING`, while
`WineGraphicsProfileGate` separately requires a future guest context handshake;
listener startup alone cannot satisfy display readiness.

Canonical artifact: 290,984 bytes, SHA-256
`9f502a88e51b3c0e257b5abc2b4dd2ad72fe37889102c3e741f4d509322095ea`.
Actual source/license/ELF verifier passed, as did 5 focused Python tests, 64/64
runtime-wine JVM tests, Android-test Kotlin compilation and debug APK assembly.
The APK entry exactly matches the staged SHA. No device/emulator is attached,
so the listener and context have never executed. Next host task: package a
trusted x86_64/Bionic guest fixture that runs through Box64 and proves the
context handshake, then add the Android window/AHardwareBuffer presenter and a
measured frame before attempting the DXVK D3D11 gate.

---

## Current Vortek guest-fixture checkpoint — 2026-08-18

This section supersedes the preceding next-host-task paragraph. The exact guest
build now also produces a project-owned x86_64/Bionic PIE
`vortek_context_fixture`. It directly loads the staged ICD, negotiates interface
3, requires Vulkan 1.3, creates/destroys one instance and emits a fixed marker
only after a final synchronous protocol call. The imported guest context path
also has exact FD-count handling and complete partial ring/context cleanup.

The strict guest verifier covers the fixture interpreter, dependency allowlist,
absence of linked Vulkan/X11/JNI/debug content, non-executable stack, stripping
and 16 KiB alignment. Canonical guest ICD: 352,600 bytes, SHA-256
`59c0bf7064a4c491dc1a886c1bbb71aebe15525dbee33e2e42c3d5f26e5abcda`.
Canonical fixture: 6,584 bytes, SHA-256
`1263513cf1e6ad296e5b855b43df854e7679f65e07f339d590ff10169e8df9f0`.

Gradle fails closed on both digests and packages the files as diagnostic-only
assets. `WineVortekGuestProbe.kt` verifies the packaged Box64 executable,
extracts both exact assets into a unique app-private no-backup directory,
sanitizes loader/Box64/socket environment, bounds execution to 30 seconds and
logs to 64 KiB, force-stops on timeout and removes the session without following
links. A pass requires exit zero, the exact guest marker and native server state
`COMPLETED`. `WineDisplayProbeDeviceTest` now requires this pass.

Verified: 5/5 focused guest build/verifier Python tests, strict actual guest
verification, 66/66 runtime-wine JVM tests, Android-test Kotlin compilation,
debug APK assembly, and byte-for-byte APK matches for the ARM64 host, x86_64 ICD
and fixture. No device/emulator is attached, so the fixture has never executed
and no context-handshake evidence may be claimed. Next: implement the Android
window/AHardwareBuffer presenter and a measured frame, then attempt the DXVK
D3D11 frame gate; audio and input remain separate subsequent gates.
