# Architecture

```text
User-owned game folder or archive
        |
        v
Bounded passive indexer
        |
        v
Engine detector + fingerprint
        |
        v
Compatibility recipe registry
        |
        v
Runtime orchestrator
   |          |             |
Native/Web   Wine/Box64   game-specific adapter
```

The detector knows file formats, not individual game titles. Compatibility recipes are separate data that can select a runtime version, input layout, save paths and safe reversible adaptations for a particular build.

Runtime code must not write directly to the launcher's database. Future native and Wine runtimes will execute outside the UI process and communicate through a versioned Android IPC contract.

## Modules

- `app`: Android UI, Storage Access Framework integration and library workflow.
- `core:detection`: platform-independent indexing rules, detector pipeline and compatibility data models.
- `core:archives`: bounded ZIP/7z/TAR readers and managed payload extraction.
- `core:adapter`: exact/subset fingerprint recipe matching and transactional reversible overlays.
- `core:input`: validated runtime-neutral touch, keyboard, mouse and gamepad profiles.
- `core:trust`: canonical signed payloads, pinned P-256 keys, revocation, artifact verification and bounded compatibility-recipe packages.
- `core:saves`: bounded immutable save snapshots, canonical digest-verified portable archives, and transactional restore inside app-managed namespaces.
- `core:runtime-api`: runtime manifest, session lifecycle and wire-value validation.
- `runtime-ipc`: versioned Binder/AIDL lifecycle, diagnostics, save-location surface and launch-time compatibility overlay transport.
- `core:storage`: bounded payload copying and immutable transactional game versions.
- current Web runtime: a separate Android process, per-game WebView profile and managed-file HTTPS origin.
- current MKXP runtime: a Binder service plus isolated SDL Activity, source-built mkxp-z/Ruby engine, read-only managed game materialization, bounded per-game/per-build save persistence, and launcher SAF export/restore; device validation remains pending.
- future runtime APKs/services: Ren'Py, LÖVE, EasyRPG and Wine.

## Trust boundaries

Imported files are untrusted. Indexing has file-count, path-depth and declared-size limits. Paths containing traversal, absolute roots or NUL characters are rejected. Detection never loads native libraries, evaluates JavaScript, imports Python/Ruby modules or starts Windows executables.

The initial Web runtime has no Internet permission, rejects external requests and navigation, disables file/content URL access, exposes no JavaScript bridge, and serves only an immutable prepared payload. It requires Android WebView multi-profile support so cookies, IndexedDB and local storage are separated by game. RPG Maker MV/MZ uses the shared input-profile model to place a D-pad and mapped key buttons over that isolated view.

The MKXP runtime never turns the imported managed payload into a writable game installation. It creates an ephemeral session tree, restores only the current RGSS save policy from `gameId + fingerprint buildId` storage, runs SDL/mkxp-z there, and atomically replaces the persistent save namespace only after SDL has joined the native thread. Standard RGSS root save files and the `Save` directory are recognized by generation; a trusted compatibility recipe may replace that policy with exact relative file/directory paths. Traversal, symbolic links, case collisions, unsupported file types and configured size/depth/count overruns fail closed. If final publication fails, cleanup retains the session workspace for recovery rather than deleting the only new save copy.

The launcher accesses that active namespace through `core:saves`, not through runtime-private session paths. Snapshot/export and runtime restore/persist share an advisory file lock across the launcher and `:mkxp_runtime` processes. A portable archive carries exact game/build identity, a canonical sorted path set, bounded sizes and the snapshot tree digest. Import publishes an immutable snapshot only after complete validation, then uses the existing staging/backup restore; malformed, truncated, wrong-build or path-colliding input cannot partially replace active saves.
