# Runtime IPC protocol v1

`runtime-ipc` contains the Android Binder surface. `core:runtime-api` contains the platform-independent values, validators, lifecycle state machine and canonical Bundle keys.

## Lifecycle

```text
CREATED -> PREPARING -> READY -> RUNNING <-> PAUSED
   |           |          |         |
   +-----------+----------+---------+-> STOPPING -> STOPPED
               every active state may also enter FAILED
```

The launcher binds explicitly, verifies the descriptor, performs a synchronous capability probe, then creates a session and issues one-way lifecycle requests. A runtime reports authoritative state through `IRuntimeSessionCallback`. Invalid transitions are protocol errors; runtimes must not silently invent another state.

The Android client uses bounded waits: 10 seconds for binding, 60 seconds for preparation and 15 seconds for the first `RUNNING` state. A failed or timed-out attempt destroys the session, unbinds the service and revokes its URI grant.

## Capability probe

Before `createSession`, the launcher sends a bounded `RuntimeProbeRequest` containing the detected engine, guest architecture, immutable fingerprint, indexed-file count and (when selected) the trusted compatibility recipe ID. The runtime returns a versioned `RuntimeProbeResult` with `supported`, a score and bounded reason codes. An unsupported result prevents session creation. If a runtime returns `requiredRecipeId`, the launcher accepts it only when it exactly matches the recipe ID in the probe and launch requests. The launch request carries a validated declarative overlay: recipe digest, disabled relative plugin paths, save paths, runtime options and launch arguments; the runtime may apply those effects to its managed copy, never to the imported original. `RuntimeBundleCodec` and `RuntimeGameContentContract` are exposed by the `runtime-ipc` Android library; the built-in MKXP service already uses this wire encoding, and future EasyRPG, Ren'Py or Wine services should reuse it.

## Executable service discovery

A verified `.aprt` package is stored metadata plus an artifact; storage alone does not make it executable. Protocol-v1 Android runtimes use this sequence:

1. The artifact must parse as a single APK and declare the signed manifest's exact `entryPointService` class.
2. Installation is delegated to Android's package installer and always requires normal platform confirmation.
3. The launcher derives the package name from the verified APK rather than guessing it from a Java class name.
4. The installed package must have the same version code, no split APKs, and a base APK whose SHA-256 equals the signed `artifactSha256`.
5. The exact service must be enabled, exported, resolvable through `io.github.megajava505.androidport.runtimeipc.RUNTIME_SERVICE_V1`, and callable with the launcher's permissions.
6. After binding, `getProtocolVersion()` and the bounded descriptor Bundle must match the signed runtime ID and version.

Only a runtime that passes all six checks is marked runnable by the route planner. A missing installation, opaque native artifact, mismatched APK or unavailable service remains visible as a verified stored package but cannot be selected for launch.

## Game-content URI

The launcher grants only the selected runtime package a read-only prefix URI of the form:

```text
content://io.github.megajava505.androidport.games/<gameId>/<contentVersionId>
```

The runtime appends normalized relative path segments and opens regular files with `ContentResolver`. Directory enumeration is available through the public `RuntimeGameContentContract.childrenUri()` pagination helper and returns only regular files/directories with display name, size and MIME type; symlinks are never exposed. The provider rejects writes, `..` traversal, absolute paths, unknown query parameters, missing managed payloads and symbolic links. The grant is revoked when the session is destroyed. Native runtimes still need a thin VFS adapter over this URI model; the launcher never exposes its private absolute filesystem path.

## Trust boundary

- The launcher binds only to an explicitly selected component whose installed APK exactly matches the signature-verified artifact.
- Every incoming and outgoing Bundle carries `protocolVersion` and is checked by the Kotlin validators.
- Game content is exposed as a narrowly granted `content://` URI or an internal `android-port://` URI. `file://` paths are forbidden.
- Bundle collections and strings are bounded before crossing Binder's transaction-size limit.
- High-volume diagnostics use a read-only `ParcelFileDescriptor`; callbacks contain only bounded events and state changes.
- Binder callbacks never contain game files, saves, authentication data or unrestricted absolute host paths.

Runtime descriptors, snapshots, diagnostics and save-location reports have strict key allowlists. Unknown keys, wrong Android value types, oversized collections, invalid paths or mismatched session IDs are protocol errors.

`RuntimeIpcKeys` is the canonical key list for protocol v1. Adding an optional key is compatible. Renaming a key, changing its meaning or changing lifecycle semantics requires a new protocol version.

The built-in Web runtime implements this Binder contract in the app's `:web_runtime` process: it validates the managed content root, answers the live engine probe, launches the isolated WebView Activity, reports save locations, propagates Activity failures and handles stop-before-attach races.

The built-in MKXP module also implements the contract through its own service and isolated SDL Activity. It materializes the bounded read-only game view, restores fingerprint-versioned RGSS saves before `READY`, passes launch options to the source-built mkxp-z/Ruby engine, and delays terminal `STOPPED`, launch-gate release and workspace deletion until SDL has joined and the save namespace has been atomically published. A publish failure becomes `save-persist-failed` and preserves a recovery workspace. Save-location callbacks expose exact recipe paths plus discovered standard slots; they do not grant launcher access to runtime-private absolute paths. Both Web and MKXP paths compile and assemble, but neither is yet evidence of a device-tested release runtime. No Ren'Py, EasyRPG or Wine runtime service is shipped yet.

This document describes the implemented launcher boundary that current and future runtime modules must satisfy; engine availability is separate from verified per-game compatibility.
