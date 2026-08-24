# MKXP RGSS device smoke test

This gate exercises the actual Android chain, not a host substitute:

`managed content provider -> Binder session -> SDLActivity -> mkxp-z/Ruby -> terminal callback -> active save store`

The synthetic projects contain public-domain test code and generated media only. They do not ship RPG Maker DLLs, official RTP files, or commercial game data. `tools/create_rgss_smoke_fixtures.py` deterministically generates their `Game.ini`, Ruby Marshal script archive, WAV, tiny PNG under a synthetic bundled RTP, ZIP, and SHA-256 manifest.

## Prerequisites

- one unlocked Android 10+ device or emulator visible to `adb devices`;
- an `arm64-v8a` or `x86_64` device ABI;
- a screen available to instrumentation, because the test verifies the rendered frame from a screenshot;
- audio output need not be recorded, but the SDL/OpenAL path must accept and decode the included WAV without failing.

## Run the automated gate

From the repository root:

```powershell
python tools/create_rgss_smoke_fixtures.py --archives-only --verify-only --output app/src/androidTest/assets/rgss-smoke
./gradlew.bat connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=io.github.megajava505.androidport.MkxpRgssDeviceSmokeTest
```

Three tests cover RGSS1/XP, RGSS2/VX, and RGSS3/VX Ace. A fourth RGSS3 test enables the audited LonaRPG compatibility module and additionally proves on-device that unknown Win32 bindings fail closed, the allowlisted `user32` and XInput fallbacks behave deterministically, the pinned KGL2 bridge loads, and `Bitmap#raw_data` survives a write/read round trip. Each test:

1. reads the matching deterministic ZIP from the test APK;
2. detects the generation without relying on a Windows executable;
3. installs the project through bounded managed storage;
4. launches the built-in `mkxp-rgss` runtime through the production Binder client;
5. observes the amber input-waiting frame, covers the SDL Activity with a separate launcher task, and requires real `PAUSED -> RUNNING` callbacks after that task closes;
6. injects Android `KEYCODE_ENTER` and requires RGSS `Input.trigger?(Input::C)` before the fixture can continue;
7. loads an 8×8 PNG exclusively through the `RTP/AndroidPortSmoke` search path, renders generation-appropriate non-ASCII text through the bundled font stack, and calls the RGSS Audio API with the generated WAV;
8. waits for a green first-run frame or blue restored-run frame, clean exit code `0`, and the full terminal callback sequence;
9. verifies the generation-specific `Save01.*`, including `input=confirmed`, then repeats the run and checks restoration from `run=1` to `run=2`;
10. removes only its UUID-scoped managed payload and active-save directories.

The screenshot assertion proves that graphics reached the display, while the save marker proves that Android keyboard input reached RGSS after an actual Activity pause/resume. The RTP, font/encoding and audio checks fail the script before save publication if their engine paths fail. The test cannot prove that a physical speaker was audible.

Portable local RTP content uses `RTP/<logical name>/...` beside `Game.ini`, where the logical name is declared by `RTP`, `RTP1`, `RTP2`, or `RTP3`. Only a single safe directory segment is accepted. Missing declared RTP packages are reported but do not reject self-contained games that declare an RTP without using it.

## Manual launcher check

For a quick UI pass, generate unpacked copies and import any `*-smoke.zip` from Android's document picker:

```powershell
python tools/create_rgss_smoke_fixtures.py --output build/rgss-smoke-fixtures
```

Prepare the imported project and select **Run in MKXP runtime**. The amber frame waits for Confirm; use a hardware Enter/Space/Z key or `adb shell input keyevent 66`. The first accepted run turns green and exits; the second turns blue because the active save was restored. Export/import of that save can then be checked with the launcher buttons.

Do not report this gate as passed from a successful host build alone. Record the device model, Android version, primary ABI, and test result in `DEVELOPMENT_LOG.md` after an actual connected run.
