# Runtime IPC protocol v1

`runtime-ipc` contains the Android Binder surface. `core:runtime-api` contains the platform-independent values, validators, lifecycle state machine and canonical Bundle keys.

## Lifecycle

```text
CREATED -> PREPARING -> READY -> RUNNING <-> PAUSED
   |           |          |         |
   +-----------+----------+---------+-> STOPPING -> STOPPED
               every active state may also enter FAILED
```

The launcher creates a session synchronously, then issues one-way lifecycle requests. A runtime reports authoritative state through `IRuntimeSessionCallback`. Invalid transitions are protocol errors; runtimes must not silently invent another state.

## Trust boundary

- The launcher binds only to an explicitly selected, signature-verified runtime component.
- Every incoming and outgoing Bundle carries `protocolVersion` and is checked by the Kotlin validators.
- Game content is exposed as a narrowly granted `content://` URI or an internal `android-port://` URI. `file://` paths are forbidden.
- Bundle collections and strings are bounded before crossing Binder's transaction-size limit.
- High-volume diagnostics use a read-only `ParcelFileDescriptor`; callbacks contain only bounded events and state changes.
- Binder callbacks never contain game files, saves, authentication data or unrestricted absolute host paths.

`RuntimeIpcKeys` is the canonical key list for protocol v1. Adding an optional key is compatible. Renaming a key, changing its meaning or changing lifecycle semantics requires a new protocol version.
