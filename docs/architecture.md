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
- `core:trust`: canonical signed payloads, pinned P-256 keys, revocation and artifact verification.
- `core:saves`: bounded immutable save snapshots and transactional restore inside app-managed namespaces.
- `core:runtime-api`: runtime manifest, session lifecycle and wire-value validation.
- `runtime-ipc`: versioned Binder/AIDL lifecycle, diagnostics and save-location surface.
- `core:storage`: bounded payload copying and immutable transactional game versions.
- current Web runtime: a separate Android process, per-game WebView profile and managed-file HTTPS origin.
- future runtime APKs/services: Ren'Py, Web/RPG Maker, MKXP, LÖVE, EasyRPG and Wine.

## Trust boundaries

Imported files are untrusted. Indexing has file-count, path-depth and declared-size limits. Paths containing traversal, absolute roots or NUL characters are rejected. Detection never loads native libraries, evaluates JavaScript, imports Python/Ruby modules or starts Windows executables.

The initial Web runtime has no Internet permission, rejects external requests and navigation, disables file/content URL access, exposes no JavaScript bridge, and serves only an immutable prepared payload. It requires Android WebView multi-profile support so cookies, IndexedDB and local storage are separated by game. RPG Maker MV/MZ uses the shared input-profile model to place a D-pad and mapped key buttons over that isolated view.
