# MKXP upstream engine integration

The Android runtime now compiles the pinned mkxp-z 2.4.2 source graph and invokes its real SDL entry point. `EngineAdapter::Run` validates the launch request, sets `SRCDIR`, constructs the full argument vector, calls `SDL_main`, and reports the engine exit status. Android builds therefore report `engineLinked=true`.

This is build and linkage evidence, not yet proof that an RGSS game works on a device. Physical-device smoke tests remain required for RGSS1, RGSS2, and RGSS3 rendering, audio, input, lifecycle, saves, RTP lookup, and failure diagnostics.

## Pinned source stack

`third_party/components.toml` records immutable revisions, licenses, local modifications, and build paths for mkxp-z, Ruby MRI, SDL2/image/ttf/sound, PhysicsFS, OpenAL Soft, FreeType, HarfBuzz, Ogg/Vorbis/Theora, pixman, uchardet, and GNU libiconv/libcharset. Verified source checkouts live in ignored `third_party/src/`; cross-built Ruby and libiconv outputs live in ignored `third_party/staged/`.

Run `python tools/validate_third_party.py` to validate the manifest. `tools/acquire_mkxp_sources.py` acquires an exact declared revision without overwriting an existing checkout. Component-specific verifiers and `tools/verify_mkxp_native.py` reject missing licenses, mismatched revisions, incorrect archive hashes, wrong ABIs, or an incomplete final ELF.

HTTPS/OpenSSL and Steamworks remain disabled. OpenAL Soft is intentionally packaged as a separate LGPL shared library; the other reviewed dependency slices are statically linked. Redistributing the runtime requires preserving all recorded component notices and the mkxp-z GPL source obligations.

## Android CMake adaptation

Upstream mkxp-z uses Meson. `runtime-mkxp/src/main/cpp/cmake/mkxp-z.cmake` mirrors the reviewed upstream source list for the Android NDK build, including the engine, MRI RGSS bindings, and MiniFFI. It targets GLES2 and generates the embedded icon, controller database, Liberation font, and non-HTTPS shaders through `embed-mkxp-file.cmake`, so Android configuration does not depend on a host Python executable.

The target links the source-built SDL, PhysicsFS, image, font, audio, pixel, encoding, Ruby, and platform libraries. Configuration is fail-closed: absent sources, licenses, staged manifests, incorrect pins, hash mismatches, ABI mismatches, or unsupported NDK/API metadata stop the build. The SDL2_ttf compatibility definition is limited to the pinned upstream struct-tag mismatch. One checked-in CMake patch generates a downstream `config.cpp` that merges `.android-port-mkxp.json` over the game's own JSON5 config. A second generates the MRI binding source that converts decompressed RGSS scripts from the validated launch encoding to UTF-8 through the pinned libiconv stack. Both require exact reviewed upstream patterns; the pinned checkout is never modified in place.

`ANDROID_PORT_MKXP_ENGINE_LINKED` is defined only for the Android adapter that links this complete target. Host adapter tests keep a source-unavailable path and validate request constraints independently of Android engine code.

## SDL lifecycle and Binder launch path

The isolated runtime Activity subclasses pinned SDL `SDLActivity`, compiling its Java sources directly from the verified checkout. SDL owns the render surface, pause/resume behavior, keyboard, touch, and controller event path. `libmkxp_runtime.so` retains the SDL Android JNI bridge and exports `AndroidPortMkxpMain`.

The Binder service materializes the read-only `content://` game tree into the runtime boundary, validates `Game.ini`, and writes only a bounded typed options overlay into the managed copy. Standard `RTP`/`RTP1`/`RTP2`/`RTP3` logical names may resolve only to safe `RTP/<name>` directories carried inside that payload; resolved and missing names are reported separately. It frames game root, RGSS generation, encoding, and launch arguments as SDL arguments. Native validation limits argument count and size; `EngineAdapter::Run` sets `SRCDIR`, `ANDROID_PORT_MKXP_CONFIG`, and `ANDROID_PORT_RGSS_ENCODING`, forwards execution to `SDL_main`, then clears all three process variables before returning the engine status.

## Ruby MRI and static extensions

`tools/build_ruby_android.py` cross-builds pinned Ruby MRI 3.1.7 with official Linux NDK r28c/API 29 for `arm64-v8a` and `x86_64`. It stages a core `libruby-static.a`, public/generated headers, and a separately combined `libruby-extensions.a`. The extension archive includes the mkxp-required `zlib` and Ruby encoding/transcoder closure; Ruby `fiddle` and `readline` are intentionally absent because their target dependencies are not part of this runtime, while mkxp supplies MiniFFI itself.

CMake verifies the staged manifest and SHA-256 values and links the extension archive under `--whole-archive`. This prevents Ruby's empty extension stub from satisfying initialization and guarantees that `Init_ext`, `Init_zlib`, `Init_objspace`, `Init_encdb`, and `Init_transdb` reach the final shared library. `tools/verify_ruby_android.py` checks every archive object, both digests, headers, target machines, and the required Ruby symbols. `Init_objspace` is part of the contract because the audited KGL2 compatibility bridge resolves Bitmap objects through `ObjectSpace._id2ref`.

GNU libiconv and libcharset are cross-built from pinned sources by `tools/build_libiconv_android.py`. Their staged archives and headers are independently hash- and ABI-verified before CMake consumes them.

## Verification and remaining runtime gate

After a Gradle build, run:

```text
python3 tools/verify_ruby_android.py --readelf <llvm-readelf> --nm <llvm-nm>
python3 tools/verify_libiconv_android.py --readelf <llvm-readelf> --nm <llvm-nm>
python3 tools/verify_mkxp_native.py --readelf <llvm-readelf>
python tools/verify_mkxp_apk.py --aapt2 <Android SDK aapt2> --zipalign <Android SDK zipalign>
```

The native verifier checks both Android ABIs, 16 KiB `LOAD` alignment, required shared-library policy, runtime config/encoding hook strings, and symbols from dependencies, SDL Android JNI, the mkxp-z engine/RGSS bindings, Ruby embedding, and Ruby static extensions. The APK verifier checks that both `libmkxp_runtime.so` and `libopenal.so` are present and uncompressed for both ABIs, that the non-exported Activity/service share the isolated runtime process, and that `zipalign -P 16` succeeds. The current debug outputs pass these checks and the Gradle unit/assemble/app compile gates.

The service defers workspace deletion until SDL's `onDestroy()` has joined the native thread, and a process-wide launch gate prevents concurrent SDLActivity loops. Non-zero native exits become `FAILED` diagnostics rather than a clean stop. Before `READY`, the service restores bounded saves from `filesDir/mkxp-saves/active/<gameId>/<fingerprintBuildId>` into the ephemeral game tree. After SDL join it atomically republishes only generation-specific `Save*.rxdata`/`.rvdata`/`.rvdata2`, the `Save` directory, or exact trusted recipe paths; save publication completes before `STOPPED` and launch-gate release. Unsafe paths, symlinks, case collisions, unsupported file types and limit overruns fail closed, and a publication failure retains the workspace for recovery. The next acceptance gate is a physical Android smoke-test matrix with legally supplied RGSS1/2/3 games. Until it passes, the project may claim a real compiled engine path, but not confirmed game compatibility or production readiness.
