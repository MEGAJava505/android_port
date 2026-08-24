# Wine display/graphics/audio/input profile baseline

This document defines the first source-only normal-game profile. It does not
enable Wine routing and it does not permit importing Winlator APK, rootfs or
downloadable component archives. `third_party/components.toml` is authoritative
for every immutable revision and license.

## Why this is separate from the headless bundle

The installed Wine 11.0 bundle deliberately omits display, graphics, audio,
font and media integrations. Those components vary by GPU and expose a much
larger native attack and compatibility surface. They therefore form a separate
verified profile layered over the stable Wine/Box64 core. A profile may become
executable only after its files, source pins and device capabilities pass their
own verifier and connected tests.

## First profile: system Vulkan / D3D9–11 / Android ALSA

The initial target is an ARM64 Android host running an x86_64 Windows GUI or
console PE:

1. The pinned Winlator app gitlink supplies the exact audited source boundary
   for its X, Vortek host, Android surface/input and audio paths. Only the
   independently exported Vortek host sources are currently built; the upstream
   APK, rootfs and component archives are not embedded.
2. Pinned Vortek 2.1 is the first Vulkan path. Its x86_64 guest client forwards
   Vulkan/Xlib-facing requests to an ARM64 Android server that uses the device's
   system Vulkan driver. This avoids making the first profile Adreno-only and
   avoids importing an opaque Turnip binary.
3. Pinned DXVK 2.6.1 supplies source-built x86_64 D3D9/10/11/DXGI DLLs. The
   profile must confirm Vulkan 1.3 and DXVK-required features before selection.
4. Pinned alsa-lib 1.2.13 is the guest audio ABI. The Android AServer protocol
   remains tied to the audited display reference and must receive bounds,
   lifecycle and connected playback tests before Wine is rebuilt with ALSA.
5. Pinned Gladio 1.0 is recorded only as a later OpenGL/WineD3D fallback. It is
   not in the first profile because upstream itself describes WineD3D support as
   limited. Turnip, VirGL, Zink and VKD3D-Proton are deferred profiles with
   separate pins and device matrices.

## Required gates

No boolean capability may come from a manifest claim alone. The production
`WineGameProcessSupervisor` remains closed until evidence records all of:

- the existing Box64/Wine/cmd.exe ARM64 Binder gate;
- a real Android surface with X client create/map/destroy and frame presentation;
- Vulkan instance/device/queue/swapchain requirements for the selected profile;
- DXVK D3D11 rendering through the exact guest/host bridge;
- Android playback start/write/drain/stop with bounded buffers;
- keyboard, pointer, touch mapping and lifecycle-safe input teardown;
- the requested network policy, including real isolation for `OFFLINE`.

The first native slice may probe/build these boundaries, but normal probes and
Mad Island routing stay unsupported until connected evidence exists.

## Implemented native slices

`libwine_display_probe.so` is a project-owned ARM64 NDK library, not copied
Winlator code. A non-exported diagnostic Activity supplies a real `SurfaceView`;
the JNI boundary dynamically loads the optional system Vulkan loader and checks
Vulkan 1.3, Android surface creation, the swapchain extension, a combined
graphics/present queue, surface formats and present modes. Driver-reported array
sizes are bounded before allocation. The build is stripped and independently
checked for AArch64, allowlisted dependencies, one JNI export and 16 KiB `LOAD`
alignment.

The exact Vortek guest source is exported and adapted into a stripped
x86_64/Bionic ICD. It requires an app-provided absolute socket, uses bounded
close-on-exec SCM_RIGHTS handling, links no Xlib or host Vulkan loader and has
only the two required Vulkan ICD exports. Its strict verifier checks the exact
inventory, licenses, ABI, dependency set, stripping and 16 KiB alignment.
The same source build also produces a project-owned x86_64/Bionic PIE fixture.
It directly loads the exact ICD, negotiates interface version 3, requires
Vulkan 1.3, creates and destroys one instance and emits a fixed success marker
only after a final synchronous protocol barrier. The fixture is diagnostic-only
and is verified for its interpreter, dependency allowlist, stripping and 16 KiB
alignment before Gradle packages both guest files as APK assets.

The matching Winlator-source Vortek host is compiled in full for ARM64/Bionic
against exact Vulkan-Headers 1.3.302. It dynamically loads system Vulkan and
does not link adrenotools, a custom driver or `libvulkan.so`. Imported socket and
ring-buffer seams receive guarded hardening; the private AHardwareBuffer-fd
shortcut is disabled. The staged library now exposes the loader probe plus a
diagnostic-only Unix listener. The listener accepts one same-UID client at an
app-private path, one context, bounded extra-data messages and cancellable
lifecycle; ring setup/cleanup, extra-data ownership and nested command headers
are additionally hardened. Its exact four-method JNI surface is verified and
kept out of the normal Wine route.

DXVK 2.6.1 is built from its exact source and four exact gitlink trees with
pinned llvm-mingw 20260616. D3D9, D3D10Core, D3D11 and DXGI are deterministic
PE32+ x86_64 DLLs with zero timestamps and verified security flags,
imports/exports, hashes and licenses. They are staged but not installed into a
Wine prefix or treated as frame evidence.

`WineDisplayProbeDeviceTest` now requires the real Android Surface/Vulkan 1.3
path, successful initialization of the packaged Vortek host, the same-UID
diagnostic listener and a Box64 execution of the exact guest fixture. A pass
requires exit code zero, the fixed guest success marker and host state
`COMPLETED`. It is compiled but has not run because no device/emulator is
attached, so no context handshake evidence exists yet. The test still has no X
window, AHardwareBuffer-presented frame, DXVK device, ALSA stream or input
mapper, and cannot open the normal process gate.
