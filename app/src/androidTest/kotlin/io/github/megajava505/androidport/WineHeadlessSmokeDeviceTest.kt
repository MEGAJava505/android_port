package io.github.megajava505.androidport

import android.content.ComponentName
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionSnapshot
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimewine.WineHeadlessDiagnosticContract
import io.github.megajava505.androidport.runtimewine.WineRuntimeArtifactContract
import io.github.megajava505.androidport.runtimewine.WineRuntimeService
import io.github.megajava505.androidport.storage.BoundedPayloadWriter
import io.github.megajava505.androidport.storage.ManagedPayloadInstaller
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicit, provisioned-device gate. Normal connected-test runs skip it; pass
 * -e runWineHeadlessSmoke true only after importing a trusted Wine artifact.
 */
@RunWith(AndroidJUnit4::class)
class WineHeadlessSmokeDeviceTest {
    @Test
    fun binderStartsBox64WineCmdAndCleansUpWineserver() {
        assumeTrue(
            "explicit Wine smoke gate was not requested",
            InstrumentationRegistry.getArguments().getString(ARG_RUN_GATE) == "true",
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(
            "arm64-v8a host is required: ${Build.SUPPORTED_ABIS.joinToString()}",
            "arm64-v8a" in Build.SUPPORTED_ABIS,
        )

        val gameRoot = context.filesDir.toPath().resolve("game-payloads").resolve(GAME_ID)
        deleteExactTree(gameRoot)
        ManagedPayloadInstaller(context.filesDir.toPath().resolve("game-payloads")).prepare(
            GAME_ID,
            VERSION_ID,
        ) { target ->
            val contents = "headless smoke placeholder".toByteArray(StandardCharsets.UTF_8)
            BoundedPayloadWriter(target).run {
                addFile(WineHeadlessDiagnosticContract.ENTRY_POINT, contents.size.toLong()) {
                    ByteArrayInputStream(contents)
                }
                report()
            }
        }

        val fingerprint = GameFingerprint(
            algorithm = "sha256",
            values = mapOf("diagnostic" to VERSION_ID),
        )
        val request = RuntimeLaunchRequest(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            gameId = GAME_ID,
            fingerprint = fingerprint,
            contentUri = GameContentProvider.rootUri(GAME_ID, VERSION_ID).toString(),
            entryPoint = WineHeadlessDiagnosticContract.ENTRY_POINT,
            runtimeOptions = mapOf(
                WineHeadlessDiagnosticContract.OPTION_KEY to WineHeadlessDiagnosticContract.OPTION_VALUE,
            ),
            compatibilityOverlay = WineHeadlessDiagnosticContract.overlay(),
        )
        val probe = RuntimeProbeRequest(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            engine = EngineKind.WINDOWS,
            architecture = GuestArchitecture.X86_64,
            fingerprint = fingerprint,
            indexedFiles = 1,
            compatibilityRecipeId = WineHeadlessDiagnosticContract.RECIPE_ID,
        )
        val target = RuntimeServiceTarget(
            component = ComponentName(context, WineRuntimeService::class.java),
            packageName = context.packageName,
            runtimeId = WineRuntimeArtifactContract.RUNTIME_ID,
            runtimeVersion = WineRuntimeArtifactContract.runtimeVersion,
        )
        val terminal = AtomicReference<RuntimeSessionSnapshot?>()
        val terminalLatch = CountDownLatch(1)
        val states = ConcurrentLinkedQueue<RuntimeSessionState>()
        val diagnostics = ConcurrentLinkedQueue<String>()

        try {
            val launched = RuntimeSessionLauncher(context).launch(target, probe, request) { event ->
                when (event) {
                    is RuntimeSessionEvent.StateChanged -> {
                        states.add(event.snapshot.state)
                        if (
                            event.snapshot.state == RuntimeSessionState.STOPPED ||
                            event.snapshot.state == RuntimeSessionState.FAILED
                        ) {
                            terminal.set(event.snapshot)
                            terminalLatch.countDown()
                        }
                    }
                    is RuntimeSessionEvent.Diagnostic -> diagnostics.add(
                        "${event.diagnostic.code}: ${event.diagnostic.message}",
                    )
                    is RuntimeSessionEvent.SaveLocationsChanged -> Unit
                }
            }
            val active = launched as? RuntimeSessionLaunchResult.Started
                ?: throw AssertionError("Wine Binder gate rejected: $launched\n${diagnostics.joinToString("\n")}")
            val logFile = context.filesDir.toPath()
                .resolve("wine-runtime/sessions")
                .resolve(active.session.sessionId)
                .resolve("logs/headless-smoke.log")
            val materializedGame = logFile.parent.parent.resolve("game")
            try {
                assertTrue(
                    "Wine gate did not terminate; states=$states diagnostics=$diagnostics log=$logFile",
                    terminalLatch.await(TERMINAL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS),
                )
                val snapshot = terminal.get() ?: throw AssertionError("terminal callback had no snapshot")
                assertEquals("states=$states diagnostics=$diagnostics log=$logFile", RuntimeSessionState.STOPPED, snapshot.state)
                assertEquals("states=$states diagnostics=$diagnostics log=$logFile", 0, snapshot.exitCode)
                assertTrue("missing PREPARING: $states", states.contains(RuntimeSessionState.PREPARING))
                assertTrue("missing READY: $states", states.contains(RuntimeSessionState.READY))
                assertTrue("missing RUNNING: $states", states.contains(RuntimeSessionState.RUNNING))
                assertTrue("missing STOPPING: $states", states.contains(RuntimeSessionState.STOPPING))
                assertTrue("missing headless pass diagnostic: $diagnostics", diagnostics.any {
                    it.startsWith("headless-smoke-passed:")
                })
                assertTrue("missing content diagnostic: $diagnostics", diagnostics.any {
                    it.startsWith("diagnostic-content-prepared:")
                })
                assertEquals(
                    "headless smoke must materialize only its exact fixture",
                    "headless smoke placeholder",
                    String(Files.readAllBytes(materializedGame.resolve(WineHeadlessDiagnosticContract.ENTRY_POINT))),
                )
            } finally {
                active.session.close()
                assertFalse("ephemeral diagnostic content was not discarded", Files.exists(materializedGame))
            }
        } finally {
            deleteExactTree(gameRoot)
        }
    }

    private fun deleteExactTree(root: Path) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private companion object {
        const val ARG_RUN_GATE = "runWineHeadlessSmoke"
        const val GAME_ID = "wine-headless-smoke"
        const val VERSION_ID = "1111111111111111111111111111111111111111111111111111111111111111"
        const val TERMINAL_TIMEOUT_MILLIS = 120_000L
    }
}
