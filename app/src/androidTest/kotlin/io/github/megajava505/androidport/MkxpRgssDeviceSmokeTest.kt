package io.github.megajava505.androidport

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.megajava505.androidport.detection.DetectorPipeline
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.detection.GameContentReader
import io.github.megajava505.androidport.detection.GameFile
import io.github.megajava505.androidport.detection.GameFileIndex
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeCompatibilityOverlay
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocations
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionSnapshot
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.storage.BoundedPayloadWriter
import io.github.megajava505.androidport.storage.ManagedPayloadInstaller
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real-device/emulator certification of Binder -> SDL -> mkxp-z and active-save restoration. */
@RunWith(AndroidJUnit4::class)
class MkxpRgssDeviceSmokeTest {
    @Test(timeout = TEST_TIMEOUT_MILLIS)
    fun rgss1RunsRendersAndRestoresSave() = runFixture(
        fixtureId = "rgss1",
        engine = EngineKind.RPG_MAKER_XP,
        saveName = "Save01.rxdata",
    )

    @Test(timeout = TEST_TIMEOUT_MILLIS)
    fun rgss2RunsRendersAndRestoresSave() = runFixture(
        fixtureId = "rgss2",
        engine = EngineKind.RPG_MAKER_VX,
        saveName = "Save01.rvdata",
    )

    @Test(timeout = TEST_TIMEOUT_MILLIS)
    fun rgss3RunsRendersAndRestoresSave() = runFixture(
        fixtureId = "rgss3",
        engine = EngineKind.RPG_MAKER_VX_ACE,
        saveName = "Save01.rvdata2",
    )

    @Test(timeout = TEST_TIMEOUT_MILLIS)
    fun rgss3CompatibilityModuleRunsStrictShims() = runFixture(
        fixtureId = "rgss3-compat",
        engine = EngineKind.RPG_MAKER_VX_ACE,
        saveName = "Save01.rvdata2",
        compatibilityModule = true,
    )

    private fun runFixture(
        fixtureId: String,
        engine: EngineKind,
        saveName: String,
        compatibilityModule: Boolean = false,
    ) {
        assertTrue(
            "MKXP smoke requires a packaged ABI; device ABIs=${Build.SUPPORTED_ABIS.joinToString()}",
            Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" },
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
        instrumentation.waitForIdleSync()

        val files = readFixture("rgss-smoke/$fixtureId-smoke.zip")
        val index = GameFileIndex.fromFiles(files.map { (path, bytes) -> GameFile(path, bytes.size.toLong()) })
        val detection = DetectorPipeline.default().detect(index)
        assertEquals(engine, detection.primary.engine)
        val entryPoint = detection.primary.entryPoint
            ?: throw AssertionError("RGSS fixture has no launch entry point: ${detection.primary}")
        val reader = GameContentReader { requested ->
            files.entries.firstOrNull { it.key.equals(requested, ignoreCase = true) }
                ?.value
                ?.let(::ByteArrayInputStream)
        }
        val fingerprint = FingerprintComputer.compute(
            index = index,
            entryPoint = entryPoint,
            additionalMarkers = detection.primary.evidence.map { it.marker },
            reader = reader,
        ).fingerprint
        val versionId = FingerprintComputer.contentVersionId(fingerprint)
        val gameId = "smoke-$fixtureId-${UUID.randomUUID()}"
        val gameRoot = context.filesDir.toPath().resolve("game-payloads").resolve(gameId)
        val activeSaveRoot = context.filesDir.toPath().resolve("mkxp-saves").resolve("active").resolve(gameId)

        try {
            ManagedPayloadInstaller(context.filesDir.toPath().resolve("game-payloads")).prepare(gameId, versionId) { target ->
                val writer = BoundedPayloadWriter(target)
                files.toSortedMap().forEach { (path, bytes) ->
                    writer.addFile(path, bytes.size.toLong()) { ByteArrayInputStream(bytes) }
                }
                writer.report()
            }

            val request = RuntimeLaunchRequest(
                protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                gameId = gameId,
                fingerprint = fingerprint,
                contentUri = GameContentProvider.rootUri(gameId, versionId).toString(),
                entryPoint = entryPoint,
                runtimeOptions = if (compatibilityModule) {
                    mapOf("androidPortCompatibilityModules" to "lona-rpg-0.8.8")
                } else {
                    emptyMap()
                },
                compatibilityOverlay = if (compatibilityModule) {
                    RuntimeCompatibilityOverlay(
                        adapterId = COMPATIBILITY_ADAPTER_ID,
                        recipeDigest = "0".repeat(64),
                        savePaths = listOf(saveName),
                    )
                } else {
                    null
                },
            )
            val probe = RuntimeProbeRequest(
                protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                engine = engine,
                architecture = detection.primary.architecture,
                fingerprint = fingerprint,
                indexedFiles = files.size,
                compatibilityRecipeId = COMPATIBILITY_ADAPTER_ID.takeIf { compatibilityModule },
            )
            val target = BuiltinWebRuntimeTargets.find(context, "mkxp-rgss")
                ?: throw AssertionError("built-in mkxp-rgss service target is unavailable")
            val launcher = RuntimeSessionLauncher(context)

            runEngine(launcher, target, probe, request, saveName, expectedRun = 1)
            assertSave(activeSaveRoot.resolve(versionId).resolve(saveName), fixtureId, expectedRun = 1)

            runEngine(launcher, target, probe, request, saveName, expectedRun = 2)
            assertSave(activeSaveRoot.resolve(versionId).resolve(saveName), fixtureId, expectedRun = 2)
        } finally {
            deleteExactTree(gameRoot)
            deleteExactTree(activeSaveRoot)
        }
    }

    private fun runEngine(
        launcher: RuntimeSessionLauncher,
        target: RuntimeServiceTarget,
        probe: RuntimeProbeRequest,
        request: RuntimeLaunchRequest,
        saveName: String,
        expectedRun: Int,
    ) {
        val terminal = AtomicReference<RuntimeSessionSnapshot?>()
        val saveLocations = AtomicReference<RuntimeSaveLocations?>()
        val states = ConcurrentLinkedQueue<RuntimeSessionState>()
        val diagnostics = ConcurrentLinkedQueue<String>()
        val terminalLatch = CountDownLatch(1)
        val result = launcher.launch(target, probe, request) { event ->
            when (event) {
                is RuntimeSessionEvent.StateChanged -> {
                    states += event.snapshot.state
                    if (event.snapshot.state.isTerminal()) {
                        terminal.set(event.snapshot)
                        terminalLatch.countDown()
                    }
                }
                is RuntimeSessionEvent.Diagnostic -> diagnostics += "${event.diagnostic.code}: ${event.diagnostic.message}"
                is RuntimeSessionEvent.SaveLocationsChanged -> saveLocations.set(event.saveLocations)
            }
        }
        val started = result as? RuntimeSessionLaunchResult.Started
            ?: throw AssertionError("MKXP launch rejected: $result\n${diagnostics.joinToString("\n")}")
        try {
            assertTrue(
                "rendered input-waiting frame was not observed",
                waitForRenderedColor(SmokeColor.WAITING),
            )
            exercisePauseResume(states)
            sendConfirmKey()
            assertTrue(
                "rendered ${if (expectedRun == 1) "green" else "blue"} post-input frame was not observed",
                waitForRenderedColor(if (expectedRun == 1) SmokeColor.FIRST_RUN else SmokeColor.RESTORED_RUN),
            )
            assertTrue(
                "MKXP did not terminate; states=$states diagnostics=$diagnostics",
                terminalLatch.await(TERMINAL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS),
            )
            val snapshot = terminal.get() ?: throw AssertionError("terminal callback had no snapshot")
            assertEquals("states=$states diagnostics=$diagnostics", RuntimeSessionState.STOPPED, snapshot.state)
            assertEquals("states=$states diagnostics=$diagnostics", 0, snapshot.exitCode)
            assertTrue("missing PREPARING callback: $states", states.contains(RuntimeSessionState.PREPARING))
            assertTrue("missing READY callback: $states", states.contains(RuntimeSessionState.READY))
            assertTrue("missing PAUSED callback: $states", states.contains(RuntimeSessionState.PAUSED))
            assertTrue(
                "missing RUNNING callback after resume: $states",
                states.count { it == RuntimeSessionState.RUNNING } >= 2,
            )
            assertTrue("missing STOPPING callback: $states", states.contains(RuntimeSessionState.STOPPING))
            assertTrue("missing STOPPED callback: $states", states.contains(RuntimeSessionState.STOPPED))
            assertTrue(
                "runtime did not report $saveName as writable",
                saveLocations.get()?.locations?.any { it.relativePath == saveName && it.writable } == true,
            )
        } finally {
            started.session.close()
        }
    }

    private fun exercisePauseResume(states: ConcurrentLinkedQueue<RuntimeSessionState>) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        val coverActivity = try {
            instrumentation.runOnMainSync {
                context.startActivity(
                    Intent(context, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                    ),
                )
            }
            monitor.waitForActivityWithTimeout(LIFECYCLE_TIMEOUT_MILLIS)
                ?: throw AssertionError("launcher cover Activity did not start")
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        try {
            assertTrue(
                "runtime Activity did not publish PAUSED when covered: $states",
                waitForStateCount(states, RuntimeSessionState.PAUSED, 1),
            )
        } finally {
            instrumentation.runOnMainSync { coverActivity.finish() }
        }
        assertTrue(
            "runtime Activity did not publish RUNNING after resume: $states",
            waitForStateCount(states, RuntimeSessionState.RUNNING, 2),
        )
        assertTrue(
            "input-waiting frame did not survive pause/resume",
            waitForRenderedColor(SmokeColor.WAITING),
        )
    }

    private fun waitForStateCount(
        states: ConcurrentLinkedQueue<RuntimeSessionState>,
        expected: RuntimeSessionState,
        count: Int,
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + LIFECYCLE_TIMEOUT_MILLIS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (states.count { it == expected } >= count) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private fun sendConfirmKey() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        instrumentation.sendKeySync(
            KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0),
        )
        SystemClock.sleep(KEY_HOLD_MILLIS)
        instrumentation.sendKeySync(
            KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0),
        )
    }

    private fun waitForRenderedColor(expected: SmokeColor): Boolean {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.elapsedRealtime() + RENDER_TIMEOUT_MILLIS
        while (SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(250)
            val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: continue
            try {
                if (containsSmokeColor(screenshot, expected)) return true
            } finally {
                screenshot.recycle()
            }
        }
        return false
    }

    private fun containsSmokeColor(bitmap: Bitmap, expected: SmokeColor): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var matches = 0
        for (index in pixels.indices step 4) {
            val color = pixels[index]
            val red = color shr 16 and 0xFF
            val green = color shr 8 and 0xFF
            val blue = color and 0xFF
            val matched = when (expected) {
                SmokeColor.WAITING -> red in 190..255 && green in 120..220 && blue in 0..90
                SmokeColor.FIRST_RUN -> red in 10..90 && green in 170..240 && blue in 50..130
                SmokeColor.RESTORED_RUN -> red in 10..90 && green in 90..170 && blue in 190..255
            }
            if (matched && ++matches >= MIN_MATCHED_PIXELS) return true
        }
        return false
    }

    private fun readFixture(assetPath: String): Map<String, ByteArray> {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val files = linkedMapOf<String, ByteArray>()
        ZipInputStream(assets.open(assetPath).buffered()).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                require(!entry.isDirectory) { "smoke fixture contains a directory entry: ${entry.name}" }
                require(entry.name !in files) { "duplicate smoke fixture path: ${entry.name}" }
                val bytes = archive.readBytes()
                require(bytes.size <= MAX_FIXTURE_FILE_BYTES) { "oversized smoke fixture path: ${entry.name}" }
                files[entry.name] = bytes
                archive.closeEntry()
            }
        }
        require(files.keys.any { it == "Game.ini" }) { "smoke fixture has no Game.ini" }
        return files
    }

    private fun assertSave(path: Path, fixtureId: String, expectedRun: Int) {
        assertTrue("persistent save was not published: $path", Files.isRegularFile(path))
        assertEquals(
            "persistent save did not record render/input completion",
            "android-port-$fixtureId-smoke-v2\nrun=$expectedRun\ninput=confirmed\n",
            Files.readAllBytes(path).toString(Charsets.UTF_8),
        )
    }

    private fun deleteExactTree(path: Path) {
        if (!Files.exists(path)) return
        path.toFile().deleteRecursively()
    }

    private companion object {
        const val TEST_TIMEOUT_MILLIS = 120_000L
        const val TERMINAL_TIMEOUT_MILLIS = 45_000L
        const val RENDER_TIMEOUT_MILLIS = 5_000L
        const val LIFECYCLE_TIMEOUT_MILLIS = 5_000L
        const val KEY_HOLD_MILLIS = 200L
        const val MIN_MATCHED_PIXELS = 100
        const val MAX_FIXTURE_FILE_BYTES = 1024 * 1024
        const val COMPATIBILITY_ADAPTER_ID = "lona-rpg-rgss3-0.8.8.3.2"

        fun RuntimeSessionState.isTerminal(): Boolean =
            this == RuntimeSessionState.STOPPED || this == RuntimeSessionState.FAILED
    }

    private enum class SmokeColor {
        WAITING,
        FIRST_RUN,
        RESTORED_RUN,
    }
}
