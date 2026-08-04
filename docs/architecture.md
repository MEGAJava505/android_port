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
- `core:runtime-api`: runtime manifest v1 models and validation; Android IPC types remain future work.
- future runtime APKs/services: Ren'Py, Web/RPG Maker, MKXP, LÖVE, EasyRPG and Wine.

## Trust boundaries

Imported files are untrusted. Indexing has file-count, path-depth and declared-size limits. Paths containing traversal, absolute roots or NUL characters are rejected. Detection never loads native libraries, evaluates JavaScript, imports Python/Ruby modules or starts Windows executables.
