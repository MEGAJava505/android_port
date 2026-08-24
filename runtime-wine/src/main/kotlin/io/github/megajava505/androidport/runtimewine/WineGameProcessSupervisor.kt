package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit

internal data class WineGameExecutionCapabilities(
    val headlessGatePassed: Boolean = false,
    val displayReady: Boolean = false,
    val audioReady: Boolean = false,
    val inputReady: Boolean = false,
    val offlineNetworkReady: Boolean = false,
) {
    fun missingFor(plan: WineGameLaunchPlan): List<String> = buildList {
        if (!headlessGatePassed) add("headless-device-gate")
        if (!displayReady) add("display-driver")
        if (!audioReady) add("audio-driver")
        if (!inputReady) add("input-bridge")
        when (plan.networkPolicy) {
            RuntimeNetworkPolicy.OFFLINE -> if (!offlineNetworkReady) add("offline-network-isolation")
            RuntimeNetworkPolicy.ASK -> add("network-user-decision")
            RuntimeNetworkPolicy.ALLOW -> Unit
        }
    }
}

internal data class WineGameProcessResult(
    val completed: Boolean,
    val code: String,
    val detail: String,
    val exitCode: Int? = null,
    val logFile: Path? = null,
    val logBytes: Long = 0,
    val droppedLogBytes: Long = 0,
)

internal fun interface WineGameProcessFactory {
    fun start(command: List<String>, workingDirectory: Path, environment: Map<String, String>): Process
}

private object SystemWineGameProcessFactory : WineGameProcessFactory {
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
            .filter { key ->
                key.startsWith("WINE") ||
                    key.startsWith("BOX64") ||
                    key == "LD_LIBRARY_PATH" ||
                    key == "LD_PRELOAD"
            }
            .toList()
            .forEach(childEnvironment::remove)
        childEnvironment.putAll(environment)
        return builder.start()
    }
}

/** Blocking process owner intended to run on a cancellable service executor. */
internal class WineGameProcessSupervisor(
    private val capabilities: WineGameExecutionCapabilities = WineGameExecutionCapabilities(),
    private val processFactory: WineGameProcessFactory = SystemWineGameProcessFactory,
    private val cleanupTimeoutMillis: Long = DEFAULT_CLEANUP_TIMEOUT_MILLIS,
    private val maxLogBytes: Long = DEFAULT_MAX_LOG_BYTES,
) {
    init {
        require(cleanupTimeoutMillis > 0 && maxLogBytes > 0)
    }

    fun execute(plan: WineGameLaunchPlan): WineGameProcessResult {
        val missing = capabilities.missingFor(plan)
        if (missing.isNotEmpty()) {
            return WineGameProcessResult(
                completed = false,
                code = "wine-game-capability-gate-closed",
                detail = missing.joinToString(",").take(MAX_DETAIL_LENGTH),
                logFile = plan.logFile,
            )
        }
        val validation = validatePlan(plan)
        if (validation != null) return validation

        var main: Process? = null
        var sink: BoundedGameLogSink? = null
        var interrupted = false
        return try {
            val activeSink = BoundedGameLogSink(plan.logFile, maxLogBytes)
            sink = activeSink
            main = processFactory.start(plan.command, plan.workingDirectory, plan.environment)
            val mainOutcome = runProcess(main, timeoutMillis = null, activeSink)
            main = null
            val cleanup = runCleanup(plan, activeSink)
            when {
                mainOutcome.exitCode != 0 -> result(
                    false,
                    "wine-game-nonzero-exit",
                    "Wine game process exited with ${mainOutcome.exitCode}",
                    mainOutcome.exitCode,
                    plan,
                    activeSink,
                )
                cleanup == null || cleanup.timedOut || cleanup.exitCode != 0 -> result(
                    false,
                    "wine-game-cleanup-failed",
                    "wineserver cleanup did not complete successfully",
                    mainOutcome.exitCode,
                    plan,
                    activeSink,
                )
                else -> result(
                    true,
                    "wine-game-exited",
                    "Wine game process and wineserver exited cleanly",
                    mainOutcome.exitCode,
                    plan,
                    activeSink,
                )
            }
        } catch (error: Exception) {
            interrupted = error is InterruptedException
            if (interrupted) Thread.interrupted()
            main?.let(::terminateQuietly)
            val activeSink = sink
            if (activeSink != null) runCleanup(plan, activeSink)
            WineGameProcessResult(
                completed = false,
                code = if (interrupted) "wine-game-interrupted" else "wine-game-start-failed",
                detail = error.javaClass.simpleName.take(MAX_DETAIL_LENGTH),
                logFile = plan.logFile,
                logBytes = activeSink?.written ?: 0,
                droppedLogBytes = activeSink?.dropped ?: 0,
            )
        } finally {
            sink?.closeQuietly()
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun validatePlan(plan: WineGameLaunchPlan): WineGameProcessResult? {
        if (plan.command.size < 3 || plan.cleanupCommand.size != 3 || plan.cleanupCommand.last() != "-k") {
            return rejected("wine-game-plan-invalid", "process plan shape is invalid", plan)
        }
        if (
            Files.isSymbolicLink(plan.workingDirectory) ||
            !Files.isDirectory(plan.workingDirectory, LinkOption.NOFOLLOW_LINKS)
        ) {
            return rejected("wine-game-working-directory-invalid", "working directory is unavailable or unsafe", plan)
        }
        val logParent = plan.logFile.parent
        if (
            logParent == null ||
            Files.isSymbolicLink(logParent) ||
            !Files.isDirectory(logParent, LinkOption.NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(plan.logFile) ||
            (Files.exists(plan.logFile, LinkOption.NOFOLLOW_LINKS) &&
                !Files.isRegularFile(plan.logFile, LinkOption.NOFOLLOW_LINKS))
        ) {
            return rejected("wine-game-log-invalid", "session log path is unavailable or unsafe", plan)
        }
        return null
    }

    private fun runCleanup(plan: WineGameLaunchPlan, sink: BoundedGameLogSink): ProcessOutcome? = runCatching {
        val cleanup = processFactory.start(plan.cleanupCommand, plan.workingDirectory, plan.environment)
        runProcess(cleanup, cleanupTimeoutMillis, sink)
    }.getOrNull()

    private fun runProcess(
        process: Process,
        timeoutMillis: Long?,
        sink: BoundedGameLogSink,
    ): ProcessOutcome {
        val drain = Thread({ drain(process.inputStream, sink) }, "wine-game-log-drain").apply {
            isDaemon = true
            start()
        }
        val finished = if (timeoutMillis == null) {
            process.waitFor()
            true
        } else {
            process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
        }
        if (!finished) terminateQuietly(process)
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

    private fun drain(input: InputStream, sink: BoundedGameLogSink) {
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
        completed: Boolean,
        code: String,
        detail: String,
        exitCode: Int?,
        plan: WineGameLaunchPlan,
        sink: BoundedGameLogSink,
    ) = WineGameProcessResult(
        completed = completed,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
        exitCode = exitCode,
        logFile = plan.logFile,
        logBytes = sink.written,
        droppedLogBytes = sink.dropped,
    )

    private fun rejected(code: String, detail: String, plan: WineGameLaunchPlan) = WineGameProcessResult(
        completed = false,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
        logFile = plan.logFile,
    )

    private data class ProcessOutcome(val timedOut: Boolean, val exitCode: Int?)

    private class BoundedGameLogSink(path: Path, private val limit: Long) {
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
        const val DEFAULT_CLEANUP_TIMEOUT_MILLIS = 10_000L
        const val DEFAULT_MAX_LOG_BYTES = 4L * 1024L * 1024L
        const val FORCE_STOP_GRACE_MILLIS = 2_000L
        const val LOG_DRAIN_JOIN_MILLIS = 2_000L
        const val COPY_BUFFER_BYTES = 16 * 1024
        const val MAX_DETAIL_LENGTH = 512
    }
}
