package io.github.megajava505.androidport.runtimewine

import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit

internal data class WineHeadlessSmokePlan(
    val command: List<String>,
    val cleanupCommand: List<String>,
    val environment: Map<String, String>,
    val sessionRoot: Path,
    val workingDirectory: Path,
    val requiredDirectories: List<Path>,
    val logFile: Path,
)

internal data class WineHeadlessSmokePlanResult(
    val ready: Boolean,
    val code: String,
    val detail: String,
    val plan: WineHeadlessSmokePlan? = null,
)

/** Builds only the fixed cmd.exe smoke command; it cannot launch game content. */
internal class WineHeadlessSmokePlanner(
    private val verifier: WineRuntimeBundleVerifier = WineRuntimeBundleVerifier(),
) {
    fun create(
        packagedBox64: Path,
        bundleRoot: Path,
        sessionsRoot: Path,
        sessionId: String,
    ): WineHeadlessSmokePlanResult = runCatching {
        createChecked(
            packagedBox64,
            bundleRoot,
            sessionsRoot,
            sessionId,
            verifier.verify(bundleRoot.toAbsolutePath().normalize()),
        )
    }.getOrElse { error ->
        rejected("headless-smoke-plan-io-error", error.javaClass.simpleName)
    }

    internal fun createVerified(
        packagedBox64: Path,
        bundleRoot: Path,
        sessionsRoot: Path,
        sessionId: String,
        bundleStatus: WineRuntimeBundleStatus,
    ): WineHeadlessSmokePlanResult = runCatching {
        createChecked(packagedBox64, bundleRoot, sessionsRoot, sessionId, bundleStatus)
    }.getOrElse { error ->
        rejected("headless-smoke-plan-io-error", error.javaClass.simpleName)
    }

    private fun createChecked(
        packagedBox64: Path,
        bundleRoot: Path,
        sessionsRoot: Path,
        sessionId: String,
        bundleStatus: WineRuntimeBundleStatus,
    ): WineHeadlessSmokePlanResult {
        if (!SESSION_ID.matches(sessionId) || sessionId == "." || sessionId == "..") {
            return rejected("headless-smoke-session-invalid", "invalid private session identifier")
        }
        val box64 = packagedBox64.toAbsolutePath().normalize()
        if (Files.isSymbolicLink(box64) || !Files.isRegularFile(box64, LinkOption.NOFOLLOW_LINKS)) {
            return rejected("headless-smoke-box64-missing", "packaged Box64 executable is unavailable")
        }
        val bundle = bundleRoot.toAbsolutePath().normalize()
        if (!bundleStatus.ready) return rejected(bundleStatus.code, bundleStatus.detail)

        val privateSessions = sessionsRoot.toAbsolutePath().normalize()
        if (Files.exists(privateSessions, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(privateSessions) || !Files.isDirectory(privateSessions, LinkOption.NOFOLLOW_LINKS)) {
                return rejected("headless-smoke-root-invalid", "session root must be a real directory")
            }
        }
        val session = privateSessions.resolve(sessionId).normalize()
        if (!session.startsWith(privateSessions) || session == privateSessions) {
            return rejected("headless-smoke-session-invalid", "session path escaped its private root")
        }
        if (Files.exists(session, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(session)) {
            return rejected("headless-smoke-session-invalid", "session path must not be a symlink")
        }

        val wine64 = bundle.resolve("wine/bin/wine64")
        val wineserver = bundle.resolve("wine/bin/wineserver")
        val cmd = bundle.resolve("wine/lib/wine/x86_64-windows/cmd.exe")
        val unixLibraries = bundle.resolve("wine/lib/wine/x86_64-unix")
        val required = listOf(wine64, wineserver, cmd)
        val missing = required.firstOrNull {
            Files.isSymbolicLink(it) || !Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS)
        }
        if (missing != null) {
            return rejected("headless-smoke-component-missing", bundle.relativize(missing).toString())
        }

        val home = session.resolve("home")
        val prefix = session.resolve("prefix")
        val temporary = session.resolve("tmp")
        val logs = session.resolve("logs")
        val environment = linkedMapOf(
            "HOME" to home.toString(),
            "TMPDIR" to temporary.toString(),
            "WINEARCH" to "win64",
            "WINEPREFIX" to prefix.toString(),
            "WINEDLLPATH" to bundle.resolve("wine/lib/wine").toString(),
            "WINESERVER" to wineserver.toString(),
            "WINEDEBUG" to "-all,err+all,warn+all",
            "BOX64_PATH" to bundle.resolve("wine/bin").toString(),
            "BOX64_LD_LIBRARY_PATH" to unixLibraries.toString(),
            "BOX64_DYNAREC" to "1",
            "BOX64_LOG" to "1",
            "BOX64_NOBANNER" to "1",
        )
        val plan = WineHeadlessSmokePlan(
            command = listOf(
                box64.toString(),
                wine64.toString(),
                cmd.toString(),
                "/d",
                "/s",
                "/c",
                "exit /b 0",
            ),
            cleanupCommand = listOf(box64.toString(), wineserver.toString(), "-k"),
            environment = environment,
            sessionRoot = session,
            workingDirectory = session,
            requiredDirectories = listOf(session, home, prefix, temporary, logs),
            logFile = logs.resolve("headless-smoke.log"),
        )
        return WineHeadlessSmokePlanResult(
            ready = true,
            code = "headless-smoke-plan-ready",
            detail = "fixed Box64 to Wine cmd.exe gate is ready",
            plan = plan,
        )
    }

    private fun rejected(code: String, detail: String) = WineHeadlessSmokePlanResult(
        ready = false,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
    )

    private companion object {
        val SESSION_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        const val MAX_DETAIL_LENGTH = 512
    }
}

internal data class WineHeadlessSmokeResult(
    val passed: Boolean,
    val code: String,
    val detail: String,
    val exitCode: Int? = null,
    val logFile: Path? = null,
    val logBytes: Long = 0,
    val droppedLogBytes: Long = 0,
)

internal fun interface WineSmokeProcessFactory {
    fun start(command: List<String>, workingDirectory: Path, environment: Map<String, String>): Process
}

private object SystemWineSmokeProcessFactory : WineSmokeProcessFactory {
    override fun start(
        command: List<String>,
        workingDirectory: Path,
        environment: Map<String, String>,
    ): Process {
        val builder = ProcessBuilder(command)
            .directory(workingDirectory.toFile())
            .redirectErrorStream(true)
        val childEnvironment = builder.environment()
        childEnvironment.keys
            .filter { it.startsWith("WINE") || it.startsWith("BOX64") }
            .toList()
            .forEach(childEnvironment::remove)
        childEnvironment.putAll(environment)
        return builder.start()
    }
}

/** Executes the fixed smoke plan with bounded diagnostics and wineserver cleanup. */
internal class WineHeadlessSmokeExecutor(
    private val processFactory: WineSmokeProcessFactory = SystemWineSmokeProcessFactory,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val cleanupTimeoutMillis: Long = DEFAULT_CLEANUP_TIMEOUT_MILLIS,
    private val maxLogBytes: Long = DEFAULT_MAX_LOG_BYTES,
) {
    init {
        require(timeoutMillis > 0 && cleanupTimeoutMillis > 0 && maxLogBytes > 0)
    }

    fun execute(plan: WineHeadlessSmokePlan): WineHeadlessSmokeResult {
        var mainStarted = false
        var activeMain: Process? = null
        var sink: BoundedLogSink? = null
        return try {
            prepareDirectories(plan)
            val activeSink = BoundedLogSink(plan.logFile, maxLogBytes)
            sink = activeSink
            val main = processFactory.start(plan.command, plan.workingDirectory, plan.environment)
            activeMain = main
            mainStarted = true
            val mainOutcome = runProcess(main, timeoutMillis, activeSink)
            activeMain = null
            val cleanupOutcome = runCatching {
                val cleanup = processFactory.start(plan.cleanupCommand, plan.workingDirectory, plan.environment)
                runProcess(cleanup, cleanupTimeoutMillis, activeSink)
            }.getOrNull()

            when {
                mainOutcome.timedOut -> result(
                    false,
                    "headless-smoke-timeout",
                    "Wine smoke process timed out",
                    null,
                    plan,
                    activeSink,
                )
                mainOutcome.exitCode != 0 -> result(
                    false,
                    "headless-smoke-nonzero-exit",
                    "Wine smoke process exited with ${mainOutcome.exitCode}",
                    mainOutcome.exitCode,
                    plan,
                    activeSink,
                )
                cleanupOutcome == null || cleanupOutcome.timedOut || cleanupOutcome.exitCode != 0 -> result(
                    false,
                    "headless-smoke-cleanup-failed",
                    "wineserver cleanup did not complete successfully",
                    mainOutcome.exitCode,
                    plan,
                    activeSink,
                )
                else -> result(
                    true,
                    "headless-smoke-passed",
                    "Box64 launched Wine cmd.exe and returned zero",
                    mainOutcome.exitCode,
                    plan,
                    activeSink,
                )
            }
        } catch (error: Exception) {
            activeMain?.let(::terminateQuietly)
            val activeSink = sink
            if (mainStarted && activeSink != null) {
                runCatching {
                    val cleanup = processFactory.start(plan.cleanupCommand, plan.workingDirectory, plan.environment)
                    runProcess(cleanup, cleanupTimeoutMillis, activeSink)
                }
            }
            if (error is InterruptedException) Thread.currentThread().interrupt()
            WineHeadlessSmokeResult(
                passed = false,
                code = if (mainStarted) "headless-smoke-io-error" else "headless-smoke-start-failed",
                detail = error.javaClass.simpleName.take(MAX_DETAIL_LENGTH),
                logFile = plan.logFile,
            )
        } finally {
            sink?.closeQuietly()
        }
    }

    private fun prepareDirectories(plan: WineHeadlessSmokePlan) {
        for (directory in plan.requiredDirectories) {
            if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                    throw IllegalStateException("unsafe smoke session directory")
                }
            } else {
                Files.createDirectories(directory)
            }
        }
        if (Files.exists(plan.logFile, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(plan.logFile)) {
            throw IllegalStateException("unsafe smoke log path")
        }
    }

    private fun runProcess(process: Process, timeout: Long, sink: BoundedLogSink): ProcessOutcome {
        val drain = Thread({ drain(process.inputStream, sink) }, "wine-smoke-log-drain").apply {
            isDaemon = true
            start()
        }
        val finished = process.waitFor(timeout, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroy()
            if (!process.waitFor(FORCE_STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                process.waitFor(FORCE_STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
        drain.join(LOG_DRAIN_JOIN_MILLIS)
        return ProcessOutcome(
            timedOut = !finished,
            exitCode = if (finished) process.exitValue() else null,
        )
    }

    private fun terminateQuietly(process: Process) {
        runCatching {
            process.destroy()
            if (!process.waitFor(FORCE_STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                process.waitFor(FORCE_STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun drain(input: InputStream, sink: BoundedLogSink) {
        runCatching {
            input.use { stream ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (count > 0) sink.write(buffer, count)
                }
            }
        }
    }

    private fun result(
        passed: Boolean,
        code: String,
        detail: String,
        exitCode: Int?,
        plan: WineHeadlessSmokePlan,
        sink: BoundedLogSink,
    ) = WineHeadlessSmokeResult(
        passed = passed,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
        exitCode = exitCode,
        logFile = plan.logFile,
        logBytes = sink.written,
        droppedLogBytes = sink.dropped,
    )

    private data class ProcessOutcome(val timedOut: Boolean, val exitCode: Int?)

    private class BoundedLogSink(path: Path, private val limit: Long) {
        private val output: OutputStream = Files.newOutputStream(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        ).buffered()
        var written = 0L
            private set
        var dropped = 0L
            private set

        @Synchronized
        fun write(buffer: ByteArray, count: Int) {
            val available = (limit - written).coerceAtLeast(0).coerceAtMost(count.toLong()).toInt()
            if (available > 0) {
                output.write(buffer, 0, available)
                written += available
            }
            dropped += count - available
        }

        @Synchronized
        fun close() = output.close()

        fun closeQuietly() {
            runCatching(::close)
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 90_000L
        const val DEFAULT_CLEANUP_TIMEOUT_MILLIS = 10_000L
        const val DEFAULT_MAX_LOG_BYTES = 1024L * 1024L
        const val FORCE_STOP_GRACE_MILLIS = 2_000L
        const val LOG_DRAIN_JOIN_MILLIS = 2_000L
        const val COPY_BUFFER_BYTES = 16 * 1024
        const val MAX_DETAIL_LENGTH = 512
    }
}
