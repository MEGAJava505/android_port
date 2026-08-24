# Windows fallback baseline

The `runtime-wine` module is a deliberately dormant Binder boundary. It packages
an exact source-built Android ARM64 Box64 executable, but normal runtime routing
does not execute it. The large Wine bundle remains a separately signed data
artifact rather than APK content. No Mesa, DXVK, VKD3D or X-server binary is
bundled; the first graphics profile currently consists of audited pinned sources
plus a project-owned Surface/Vulkan diagnostic probe. It is not listed in
`BuiltinRuntimeRegistry`, so the launcher cannot present it as runnable.

## Selected sources

`third_party/components.toml` is authoritative. The initial review baseline is:

- Winlator 11.1.0 at `6b829aaea5ba5b264364c7cc060c3a7b2ac83771`,
  used only as an architectural reference;
- Box64 0.4.5-1 at `e99ca51299ec897e6a96da6d00983d90406a836f`;
- Wine 11.0 at `db11d0fe6a169c457e23d007e20404643d067aa8`.
- llvm-mingw 20260616 at `170b7e1ec4ad1d9264e6ba320cd4d02f96299c60`
  (LLVM 22.1.8), used only as the Wine PE build toolchain; its official Linux
  archive is pinned by SHA-256 and is not bundled.

All three checkouts are acquired source-only into ignored `third_party/src/`
and their declared license files are verified. Winlator's application and
component submodules are not recursively acquired or treated as redistributable
runtime artifacts.

## Packaged Box64 artifact

`tools/build_box64_android.py` exports the exact Box64 Git tree into an ignored
build directory, applies a fail-closed adaptation for two POSIX-only upstream
Git-head generator commands, and builds an Android ARM64 PIE with NDK r28c. The
checkout itself is not modified. `tools/verify_box64_android.py` checks the exact
source/license/digest/NDK provenance, ELF64 AArch64 identity, PIE flags, public
Android shared-library dependencies, stripped state and 16 KiB `LOAD` alignment.

The currently staged and APK-packaged executable has SHA-256
`5ee4fff757594233670a7e2ac341f93ee2c4874bc6d711f365ee876c3e2f5428`. Gradle
packages the exact bytes as `lib/arm64-v8a/libbox64.so`; legacy native-library
packaging is intentionally enabled so PackageManager extracts this executable
into `nativeLibraryDir`. The service re-hashes that installed file before any
future use. The APK verifier also requires ARM64-only placement, the exact MIT
license asset, the isolated non-exported service process and APK alignment.

The first runnable target is deliberately narrower than the final architecture:
ARM64 Android host and x86_64 Windows guest only. Box32 and Wine WoW64 x86 guest
support are still experimental/unproven for this project and must remain behind
a separate device gate.

## Staged headless Wine userspace

`tools/build_wine_android.py` runs inside Linux/WSL. It exports the exact Wine
Git tree, builds host generators, compiles the Unix side for Android API 29
x86_64/Bionic with NDK r28c, and compiles PE files with pinned llvm-mingw. The
source is not patched: `_GNU_SOURCE` plus a pre-included `strings.h` supply the
Bionic declarations. The stale Wine 11.0 `wineandroid.drv` is explicitly
disabled, as are display, graphics, audio, font and media integrations, so this
is a headless execution baseline rather than a game-compatible graphics stack.

The normalized ignored staging bundle contains Box64, Wine loader/server, the
x86_64 Unix and PE closures, Wine data and exact licenses. The current verified
inventory covers 877 files and 569,410,004 bytes: 757 PE32+ x86_64 files and 30
stripped Android ELF files. `tools/verify_wine_android.py` verifies every digest,
both source pins, toolchain metadata, licenses, PE/ELF machines, Bionic shared
dependencies, PIE entry points, stripped sections and 16 KiB `LOAD` alignment.

`tools/package_wine_bundle.py` now converts that exact tree to a deterministic,
bounded ZIP data artifact with `bundle.inventory` first and then the declared
files in inventory order. The current ignored archive is 174,360,324 bytes with
SHA-256 `f95ebd2eab3442f302917eca3f55a650bfabf4034f0ef6b50df81f067fc8f448`.
It is the inner `artifact.bin` of a release-signed `.aprt`; it is not embedded in
the APK and has not been installed or executed on Android.

## Bundle inventory v1

The source-built output must be installed into APK-private storage as a
complete directory containing `bundle.inventory`. Its format is line based:

```text
android-port-wine-bundle-v1
bundleId=wine-box64-arm64-baseline-1
hostAbi=arm64-v8a
guestArchitectures=x86_64
wineRevision=db11d0fe6a169c457e23d007e20404643d067aa8
box64Revision=e99ca51299ec897e6a96da6d00983d90406a836f
winlatorReferenceRevision=6b829aaea5ba5b264364c7cc060c3a7b2ac83771
file=<lowercase-sha256>\tx\tbin/box64
file=<lowercase-sha256>\tx\twine/bin/wine64
file=<lowercase-sha256>\tx\twine/bin/wineserver
```

Every payload file must be inventoried. The verifier rejects unknown fields,
duplicate or unsafe paths, symlinks, special files, missing/unlisted files,
source-pin drift, excessive counts/sizes, and digest mismatches before anything
can execute. The `x` marker is a required semantic permission in the inventory.
After the outer artifact hash/signature and exact built-in service contract pass,
`WineRuntimeProvisioner` extracts the inner archive to a new bounded staging
directory, verifies the complete materialized tree, applies actual Unix modes and
atomically replaces `filesDir/wine-runtime/bundle`. A malformed replacement
never removes the previously verified bundle.

Passing this inventory is necessary but not sufficient for launch. A fixed
private headless gate now prepares isolated `HOME`, `WINEPREFIX` and `TMPDIR`,
executes only `Box64 -> wine64 -> cmd.exe -> exit 0`, bounds its log and timeout,
and invokes `wineserver -k`. It now uses the production launcher/Binder lifecycle
and a single cancellable execution slot; only an exact internal probe, option and
overlay contract can reach it, while every normal game probe remains unsupported.
Provisioning and execution serialize on the same cross-process bundle lock. A
cached inventory generation avoids redundant prepare hashing, but the complete
bundle is always reverified under that lock immediately before execution and the
lock remains held until process cleanup.

The diagnostic Binder gate now also traverses the real read-only game provider.
It atomically materializes one tightly bounded placeholder file under its private
session, verifies the exact shape, and discards that ephemeral payload when the
session is destroyed. This checks the content grant/provider boundary without
letting the diagnostic contract choose or execute a game executable.

The normal-game preparation layer is implemented but deliberately unreachable
from routing. `WineContentMaterializer` copies a paged `content://` tree through
staging with entry/file/total/depth limits, rejects unsafe or case-colliding
paths and size changes, applies recipe-disabled paths, and never publishes a
partial result. `WineGameWorkspaceManager` reserves a unique ephemeral session,
requires an x86_64 Windows GUI/console PE, and holds the persistent
per-game/per-fingerprint prefix lease for its lifetime. A separate planner builds
only the fixed shell-free `Box64 -> wine64 -> selected PE` argument vector and
private environment. The process supervisor bounds logs, handles cancellation,
terminates wineserver, and defaults to a closed capability gate: headless device
evidence, display, audio, input and the requested network policy must all be
proven before it can create a process.

The first display-profile slice is documented in
`GRAPHICS_PROFILE_BASELINE.md`. It pins and audits the exact Winlator app,
Vortek and Gladio gitlinks plus DXVK 2.6.1 and alsa-lib 1.2.13 source checkouts;
no upstream binary archive is imported. The project-owned ARM64
`libwine_display_probe.so` receives a real non-exported Activity `SurfaceView`
and dynamically checks system Vulkan 1.3, Android-surface extensions,
`VK_KHR_swapchain`, a graphics+present queue, formats and present modes.
`tools/verify_wine_display_probe.py` requires a stripped AArch64 shared object,
an allowlisted Android dependency set, one exact JNI export and 16 KiB `LOAD`
alignment. A full source-built `libwine_vortek_host.so` is also packaged after
strict provenance/ELF verification. It exposes the loader probe and a bounded
same-UID, single-client diagnostic context listener through exactly four JNI
methods; normal routing does not call it. The APK also contains an exact
x86_64/Bionic direct-ICD context fixture and guest library solely for the opt-in
Box64 diagnostic gate. A passing combined probe is only one input: the profile
gate separately requires a successful guest context handshake, X
lifecycle, a DXVK D3D11 frame, audio, input and network-policy evidence.

The opt-in headless instrumentation test compiles and runs only when
`runWineHeadlessSmoke=true` is supplied after a trusted artifact has been
imported. It has not run on Android, so X/display, graphics, audio, input and Wine
save integration remain unimplemented. DXVK/VKD3D and GPU-specific Mesa drivers
  require their own exact revisions, licenses, verifiers and device matrix before
  being added to a bundle. The current host checkpoint passes 66 `runtime-wine`
JVM tests plus app unit tests and both debug APK builds.

After installing the debug and test APKs without clearing the launcher's data,
the focused gate can be invoked with:

```text
adb shell am instrument -w \
  -e runWineHeadlessSmoke true \
  -e class io.github.megajava505.androidport.WineHeadlessSmokeDeviceTest \
  io.github.megajava505.androidport.test/androidx.test.runner.AndroidJUnitRunner
```

The test fails if no trusted bundle has already been activated. Its assertion
reports the retained private log path and bounded recorded/dropped byte counts.

The independent Surface/Vulkan gate can be requested on a compatible ARM64
device with:

```text
adb shell am instrument -w \
  -e runWineDisplayProbe true \
  -e class io.github.megajava505.androidport.WineDisplayProbeDeviceTest \
  io.github.megajava505.androidport.test/androidx.test.runner.AndroidJUnitRunner
```

It verifies surface/present capability, Vortek system-loader initialization,
diagnostic listener startup and a direct Vortek instance create/destroy from the
packaged x86_64 fixture through Box64. The gate has not executed without an
attached device; it does not run X, DXVK, Wine or a game, and no result is
currently persisted as production evidence.
