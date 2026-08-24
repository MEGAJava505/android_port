package io.github.megajava505.androidport.runtimewine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineHeadlessSmokeGateTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun plannerBuildsOnlyFixedCmdSmokeCommandAndPrivateEnvironment() {
        val root = temporary.newFolder().toPath()
        val bundle = createBundle(root.resolve("bundle"))
        val packagedBox64 = Files.write(root.resolve("libbox64.so"), byteArrayOf(1, 2, 3))

        val result = WineHeadlessSmokePlanner().create(
            packagedBox64 = packagedBox64,
            bundleRoot = bundle,
            sessionsRoot = root.resolve("sessions"),
            sessionId = "session-1",
        )

        assertTrue(result.detail, result.ready)
        assertEquals("headless-smoke-plan-ready", result.code)
        val plan = requireNotNull(result.plan)
        assertEquals(packagedBox64.toAbsolutePath().toString(), plan.command[0])
        assertTrue(Paths.get(plan.command[1]).endsWith(Paths.get("wine", "bin", "wine64")))
        assertTrue(
            Paths.get(plan.command[2]).endsWith(
                Paths.get("wine", "lib", "wine", "x86_64-windows", "cmd.exe"),
            ),
        )
        assertEquals(listOf("/d", "/s", "/c", "exit /b 0"), plan.command.drop(3))
        assertEquals("-k", plan.cleanupCommand.last())
        assertEquals("win64", plan.environment["WINEARCH"])
        assertEquals("1", plan.environment["BOX64_DYNAREC"])
        assertFalse("LD_LIBRARY_PATH" in plan.environment)
        assertNull(plan.command.find { it.contains("game", ignoreCase = true) })
    }

    @Test
    fun plannerRejectsUnsafeSessionIdentifier() {
        val root = temporary.newFolder().toPath()
        val bundle = createBundle(root.resolve("bundle"))
        val packagedBox64 = Files.write(root.resolve("libbox64.so"), byteArrayOf(1))

        val result = WineHeadlessSmokePlanner().create(
            packagedBox64,
            bundle,
            root.resolve("sessions"),
            "../escape",
        )

        assertFalse(result.ready)
        assertEquals("headless-smoke-session-invalid", result.code)
    }

    @Test
    fun executorPassesZeroExitAndBoundsCombinedDiagnostics() {
        val plan = executionPlan()
        val factory = FakeProcessFactory(
            FakeProcess(0, "0123456789"),
            FakeProcess(0, "ok"),
        )
        val executor = WineHeadlessSmokeExecutor(
            processFactory = factory,
            timeoutMillis = 100,
            cleanupTimeoutMillis = 100,
            maxLogBytes = 5,
        )

        val result = executor.execute(plan)

        assertTrue(result.detail, result.passed)
        assertEquals("headless-smoke-passed", result.code)
        assertEquals(0, result.exitCode)
        assertEquals(5, result.logBytes)
        assertEquals(7, result.droppedLogBytes)
        assertEquals("01234", String(Files.readAllBytes(plan.logFile), StandardCharsets.UTF_8))
        assertEquals(listOf(plan.command, plan.cleanupCommand), factory.commands)
    }

    @Test
    fun executorReportsNonzeroWineExitAfterCleanup() {
        val plan = executionPlan()
        val executor = WineHeadlessSmokeExecutor(
            processFactory = FakeProcessFactory(FakeProcess(53, "failed"), FakeProcess(0, "cleanup")),
            timeoutMillis = 100,
            cleanupTimeoutMillis = 100,
        )

        val result = executor.execute(plan)

        assertFalse(result.passed)
        assertEquals("headless-smoke-nonzero-exit", result.code)
        assertEquals(53, result.exitCode)
    }

    @Test
    fun executorTerminatesTimedOutProcessAndStillRunsCleanup() {
        val plan = executionPlan()
        val hanging = FakeProcess(null, "waiting")
        val factory = FakeProcessFactory(hanging, FakeProcess(0, "cleanup"))
        val executor = WineHeadlessSmokeExecutor(
            processFactory = factory,
            timeoutMillis = 1,
            cleanupTimeoutMillis = 100,
        )

        val result = executor.execute(plan)

        assertFalse(result.passed)
        assertEquals("headless-smoke-timeout", result.code)
        assertTrue(hanging.destroyCalled)
        assertEquals(2, factory.commands.size)
    }

    private fun executionPlan(): WineHeadlessSmokePlan {
        val session = temporary.newFolder().toPath().resolve("session")
        val logs = session.resolve("logs")
        return WineHeadlessSmokePlan(
            command = listOf("box64", "wine64", "cmd.exe"),
            cleanupCommand = listOf("box64", "wineserver", "-k"),
            environment = mapOf("WINEPREFIX" to session.resolve("prefix").toString()),
            sessionRoot = session,
            workingDirectory = session,
            requiredDirectories = listOf(session, session.resolve("prefix"), logs),
            logFile = logs.resolve("headless-smoke.log"),
        )
    }

    private fun createBundle(root: Path): Path {
        val payloads = linkedMapOf(
            "bin/box64" to "box64",
            "wine/bin/wine64" to "wine64",
            "wine/bin/wineserver" to "wineserver",
            "wine/lib/wine/x86_64-windows/cmd.exe" to "cmd",
        )
        payloads.forEach { (relative, contents) ->
            val target = root.resolve(relative)
            Files.createDirectories(target.parent)
            Files.write(target, contents.toByteArray(StandardCharsets.UTF_8))
        }
        val inventory = buildString {
            appendLine(WineRuntimeBaseline.BUNDLE_MAGIC)
            appendLine("bundleId=${WineRuntimeBaseline.BUNDLE_ID}")
            appendLine("hostAbi=${WineRuntimeBaseline.HOST_ABI}")
            appendLine("guestArchitectures=${WineRuntimeBaseline.GUEST_ARCHITECTURES}")
            appendLine("wineRevision=${WineRuntimeBaseline.WINE_REVISION}")
            appendLine("box64Revision=${WineRuntimeBaseline.BOX64_REVISION}")
            appendLine("winlatorReferenceRevision=${WineRuntimeBaseline.WINLATOR_REFERENCE_REVISION}")
            payloads.forEach { (relative, contents) ->
                val mode = if (relative in WineRuntimeBaseline.requiredExecutables) "x" else "r"
                appendLine("file=${sha256(contents)}\t$mode\t$relative")
            }
        }
        Files.write(root.resolve(WineRuntimeBaseline.INVENTORY_NAME), inventory.toByteArray(StandardCharsets.UTF_8))
        return root
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private class FakeProcessFactory(vararg processes: FakeProcess) : WineSmokeProcessFactory {
        private val processes = ArrayDeque(processes.toList())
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
        exitCode: Int?,
        output: String,
    ) : Process() {
        private val input = ByteArrayInputStream(output.toByteArray(StandardCharsets.UTF_8))
        private var currentExitCode = exitCode
        var destroyCalled = false
            private set

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
        override fun waitFor(): Int = currentExitCode ?: throw InterruptedException("still running")

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = currentExitCode != null

        override fun exitValue(): Int = currentExitCode ?: throw IllegalThreadStateException("still running")

        override fun destroy() {
            destroyCalled = true
            currentExitCode = -1
        }

        override fun destroyForcibly(): Process {
            destroy()
            return this
        }

        override fun isAlive(): Boolean = currentExitCode == null
    }
}
