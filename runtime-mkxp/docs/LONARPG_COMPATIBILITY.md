# LonaRPG 0.8.8.3.2 compatibility adapter

This adapter targets one inspected, user-owned RGSS3 build. No game script, asset, save, executable, or proprietary DLL is copied into the repository or APK.

## Exact match

The APK-authenticated recipe `lona-rpg-rgss3-0.8.8.3.2` is selected only when the imported fingerprint contains both values:

- `file:data/scripts.rvdata2 = 08710c285c50c4fc741c571cefa45270a422f4346fd1bf951d29633c2a57ba60`
- `file:game.ini = 294e8a1b4946e1f136eeca842bca654455edf77e39cea822921374f1845ff860`

A changed build does not inherit the adapter accidentally. It falls back to normal detection and, where required, the Windows runtime route.

## Audited behavior

The recipe selects `mkxp-rgss`, disables only `Data/Scripts/Frames/RVscript/490_F1AltEnterF12.rb`, and enables the hardcoded module ID `lona-rpg-0.8.8`. The runtime never accepts Ruby source from this option. It resolves the ID against an APK-owned allowlist, rejects a game tree that already uses the reserved `.android-port-runtime` path, and installs only these trusted scripts into the ephemeral session:

- pinned mkxp-z CC0 `win32_wrap.rb` with tolerant errors disabled;
- allowlisted `user32`, `gdi32`, keyboard, clipboard and XInput fallbacks used by the inspected build;
- pinned mkxp-z CC0 `kgl2_wrap.rb`;
- a postload patch that restores the native Bitmap constructor and maps the game's 32-bit `RtlMoveMemory` helpers to mkxp-z `raw_data`, `raw_data=` and `to_file`, including the RGSS BGRA ↔ mkxp-z RGBA channel conversion required by the palette fallback.

The local Win32 extension also replaces MiniFFI's early `Call` alias with dynamic dispatch to `call`. Lona's clipboard script uses the capitalized spelling; without this bridge it would bypass the audited Ruby wrappers and enter the original native FFI path.

Unknown bindings fail during construction. This is intentional: the optional mouse DLL is already guarded by the game, and the palette optimization DLL then selects its existing pure-Ruby fallback instead of appearing to load and failing later. The removed F1/Alt+Enter/F12 hook has no portable Android purpose.

The recipe declares `Save01.rvdata2` through `Save42.rvdata2`, `SavAuto.rvdata2`, `SavDoomMode.rvdata2`, `GameLona.ini`, and `GameMods.ini` as persistent data. The original imported game remains read-only; changes live in the fingerprint-scoped active-save namespace.

## Verification and remaining gate

Host tests verify recipe validity/matching, the module allowlist, reserved output paths, preload/postload order and deterministic fixtures. A Ruby 3.3 contract test loads the real pinned/local stack and exercises strict rejection, optional-DLL fallback, lowercase/capitalized Win32 dispatch, window/XInput, KGL2 and Bitmap behavior. The native verifiers require `Init_objspace`, so the KGL2 bridge cannot silently lose its Ruby extension dependency. The debug APK contains the pinned upstream scripts and local patches, both Android ABIs, and passes the 16 KiB packaging verifier.

`MkxpRgssDeviceSmokeTest.rgss3CompatibilityModuleRunsStrictShims` is the device gate for strict unknown-DLL rejection, the safe window/XInput fallbacks, KGL2 loading, Bitmap raw-data round trip, rendering, lifecycle and save restoration. It has compiled but has not run because no Android device or emulator is connected. The real LonaRPG build is likewise not yet claimed compatible.
