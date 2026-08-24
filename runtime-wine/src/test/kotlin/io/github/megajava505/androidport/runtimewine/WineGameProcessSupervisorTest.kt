package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineGameProcessSupervisorTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun productionDefaultsRejectExecutionBeforeStartingProcess() {
        val factory = FakeFactory(FakeProcess(0, "must-not-run"))
        val result = WineGameProcessSupervisor(processFactory = factory).execute(plan())

        assertFalse(result.completed)
        assertEquals("wine-game-capability-gate-closed", result.code)
        assertTrue(result.detail.contains("headless-device-gate"))
        assertTrue(result.detail.contains("display-driver"))
        assertTrue(result.detail.contains("audio-driver"))
        assertTrue(result.detail.contains("input-bridge"))
        assertTrue(result.detail.contains("offline-network-isolation"))
        assertTrue(factory.commands.isEmpty())
    }

    @Test
    fun provenCapabilitiesRunGameThenCleanupAndBoundLogs() {
        val plan = plan(networkPolicy = RuntimeNetworkPolicy.ALLOW)
        val factory = FakeFactory(
            FakeProcess(0, "0123456789"),
            FakeProcess(0, "cleanup"),
        )
        val result = WineGameProcessSupervisor(
            capabilities = provenCapabilities(),
            processFactory = factory,
            cleanupTimeoutMillis = 100,
            maxLogBytes = 8,
        ).execute(plan)

        assertTrue(result.detail, result.completed)
        assertEquals("wine-game-exited", result.code)
        assertEquals(0, result.exitCode)
        assertEquals(8L, result.logBytes)
        assertEquals(9L, result.droppedLogBytes)
        assertEquals("01234567", String(Files.readAllBytes(plan.logFile), StandardCharsets.UTF_8))
        assertEquals(listOf(plan.command, plan.cleanupCommand), factory.commands)
    }

    @Test
    fun reportsNonzeroGameExitAfterSuccessfulCleanup() {
        val plan = plan(networkPolicy = RuntimeNetworkPolicy.ALLOW)
        val result = WineGameProcessSupervisor(
            capabilities = provenCapabilities(),
            processFactory = FakeFactory(FakeProcess(42, "failed"), FakeProcess(0, "cleanup")),
            cleanupTimeoutMillis = 100,
        ).execute(plan)

        assertFalse(result.completed)
        assertEquals("wine-game-nonzero-exit", result.code)
        assertEquals(42, result.exitCode)
    }

    @Test
    fun askNetworkPolicyCannotBypassUserDecision() {
        val factory = FakeFactory(FakeProcess(0, "must-not-run"))
        val result = WineGameProcessSupervisor(
            capabilities = provenCapabilities(),
            processFactory = factory,
        ).execute(plan(networkPolicy = RuntimeNetworkPolicy.ASK))

        assertFalse(result.completed)
        assertEquals("wine-game-capability-gate-closed", result.code)
        assertTrue(result.detail.contains("network-user-decision"))
        assertTrue(factory.commands.isEmpty())
    }

    @Test
    fun cleanupFailureFailsOtherwiseSuccessfulRun() {
        val plan = plan(networkPolicy = RuntimeNetworkPolicy.ALLOW)
        val result = WineGameProcessSupervisor(
            capabilities = provenCapabilities(),
            processFactory = FakeFactory(FakeProcess(0, "game"), FakeProcess(9, "cleanup failed")),
            cleanupTimeoutMillis = 100,
        ).execute(plan)

        assertFalse(result.completed)
        assertEquals("wine-game-cleanup-failed", result.code)
        assertEquals(0, result.exitCode)
    }

    private fun plan(networkPolicy: RuntimeNetworkPolicy = RuntimeNetworkPolicy.OFFLINE): WineGameLaunchPlan {
        val root = temporary.newFolder().toPath()
        val working = root.resolve("game")
        val logs = root.resolve("logs")
        Files.createDirectories(working)
        Files.createDirectories(logs)
        return WineGameLaunchPlan(
            command = listOf("box64", "wine64", "Game.exe"),
            cleanupCommand = listOf("box64", "wineserver", "-k"),
            environment = mapOf("WINEPREFIX" to root.resolve("prefix").toString()),
            workingDirectory = working,
            logFile = logs.resolve("session.log"),
            networkPolicy = networkPolicy,
            inputProfileId = null,
        )
    }

    private fun provenCapabilities() = WineGameExecutionCapabilities(
        headlessGatePassed = true,
        displayReady = true,
        audioReady = true,
        inputReady = true,
        offlineNetworkReady = false,
    )

    private class FakeFactory(vararg values: FakeProcess) : WineGameProcessFactory {
        private val processes = ArrayDeque(values.toList())
        val commands = mutableListOf<List<String>>()

        override fun start(
            command: List<String>,
            workingDirectory: Path,
            environment: Map<String, String>,
        ): Process {
            commands += command
            return processes.removeFirst()
        }
    }

    private class FakeProcess(
        private var code: Int?,
        output: String,
    ) : Process() {
        private val input = ByteArrayInputStream(output.toByteArray(StandardCharsets.UTF_8))

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
        override fun waitFor(): Int = code ?: throw InterruptedException("still running")
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = code != null
        override fun exitValue(): Int = code ?: throw IllegalThreadStateException("still running")
        override fun destroy() {
            code = -1
        }
        override fun destroyForcibly(): Process {
            destroy()
            return this
        }
    }
}
