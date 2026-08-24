package io.github.megajava505.androidport.runtimewine

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class WineVortekGuestProbeStatus {
    PASSED,
    LISTENER_NOT_READY,
    BOX64_UNAVAILABLE,
    ASSET_INVALID,
    START_FAILED,
    TIMED_OUT,
    NONZERO_EXIT,
    SUCCESS_MARKER_MISSING,
    HOST_COMPLETION_MISSING,
    INTERNAL_ERROR,
}

data class WineVortekGuestProbeResult(
    val status: WineVortekGuestProbeStatus,
    val detail: String,
    val exitCode: Int? = null,
    val output: String = "",
) {
    val passed: Boolean
        get() = status == WineVortekGuestProbeStatus.PASSED
}

/** Runs only the project-owned x86_64 context fixture through packaged Box64. */
object WineVortekGuestProbe {
    private const val GUEST_ASSET = "vortek/libvulkan_vortek.so"
    private const val FIXTURE_ASSET = "vortek/vortek_context_fixture"
    private const val SUCCESS_MARKER = "ANDROID_PORT_VORTEK_CONTEXT_OK interface=3 api=0x"
    private const val FRAME_MARKER = "ANDROID_PORT_VORTEK_FRAME_OK window=1 size="
    private const val MAX_ASSET_BYTES = 2L * 1024L * 1024L
    private const val MAX_OUTPUT_BYTES = 64 * 1024
    private const val TIMEOUT_MILLIS = 30_000L
    private const val COMPLETION_WAIT_MILLIS = 2_000L
    private const val STOP_GRACE_MILLIS = 1_000L
    private val sequence = AtomicLong()

    fun execute(
        context: Context,
        server: WineVortekDiagnosticServer,
    ): WineVortekGuestProbeResult {
        if (server.state() != WineVortekDiagnosticState.LISTENING) {
            return rejected(
                WineVortekGuestProbeStatus.LISTENER_NOT_READY,
                "diagnostic listener is not ready",
            )
        }
        val box64 = File(context.applicationInfo.nativeLibraryDir, "libbox64.so").toPath()
        val box64Status = PackagedBox64Verifier().verify(box64, BuildConfig.BOX64_SHA256)
        if (!box64Status.ready) {
            return rejected(WineVortekGuestProbeStatus.BOX64_UNAVAILABLE, box64Status.code)
        }

        val root = File(context.noBackupFilesDir, "vtg").toPath().toAbsolutePath().normalize()
        var session: Path? = null
        var process: Process? = null
        var assetsReady = false
        return try {
            Files.createDirectories(root)
            if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                return rejected(WineVortekGuestProbeStatus.ASSET_INVALID, "unsafe fixture root")
            }
            val suffix = java.lang.Long.toUnsignedString(
                System.nanoTime() xor sequence.incrementAndGet(),
                36,
            )
            val activeSession = root.resolve("s${suffix.takeLast(10)}").normalize()
            if (activeSession.parent != root) {
                return rejected(WineVortekGuestProbeStatus.ASSET_INVALID, "fixture path escaped")
            }
            Files.createDirectory(activeSession)
            session = activeSession
            val guest = activeSession.resolve("libvulkan_vortek.so")
            val fixture = activeSession.resolve("vortek_context_fixture")
            extractAsset(
                context,
                GUEST_ASSET,
                guest,
                BuildConfig.VORTEK_GUEST_SHA256,
            )
            extractAsset(
                context,
                FIXTURE_ASSET,
                fixture,
                BuildConfig.VORTEK_CONTEXT_FIXTURE_SHA256,
            )
            if (!fixture.toFile().setExecutable(true, true)) {
                return rejected(WineVortekGuestProbeStatus.ASSET_INVALID, "fixture chmod failed")
            }
            assetsReady = true

            val builder = ProcessBuilder(
                box64.toString(),
                fixture.toString(),
                guest.toString(),
            ).directory(activeSession.toFile()).redirectErrorStream(true)
            val environment = builder.environment()
            environment.keys.filter { key ->
                key.startsWith("BOX64") ||
                    key.startsWith("ANDROID_PORT_") ||
                    key == "LD_LIBRARY_PATH" ||
                    key == "LD_PRELOAD"
            }.toList().forEach(environment::remove)
            environment["ANDROID_PORT_VORTEK_SOCKET"] = server.socketFile.canonicalPath
            environment["BOX64_DYNAREC"] = "1"
            environment["BOX64_LOG"] = "1"
            environment["BOX64_NOBANNER"] = "1"
            environment["BOX64_LD_LIBRARY_PATH"] = activeSession.toString()

            val activeProcess = builder.start()
            process = activeProcess
            val output = ByteArrayOutputStream()
            val drain = Thread(
                { drainBounded(activeProcess, output) },
                "vortek-guest-probe-log",
            ).apply {
                isDaemon = true
                start()
            }
            val finished = activeProcess.waitFor(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
            if (!finished) terminate(activeProcess)
            drain.join(STOP_GRACE_MILLIS)
            if (drain.isAlive) {
                drain.interrupt()
                drain.join(STOP_GRACE_MILLIS)
            }
            val text = output.toString(Charsets.UTF_8.name())
            val exitCode = if (finished) activeProcess.exitValue() else null
            process = null
            val serverState = if (
                finished && exitCode == 0 &&
                SUCCESS_MARKER in text && FRAME_MARKER in text &&
                "rgba=51,102,204,255" in text
            ) {
                awaitCompletion(server)
            } else {
                server.state()
            }
            evaluate(finished, exitCode, text, serverState)
        } catch (error: Exception) {
            process?.let(::terminate)
            val status = when {
                error is InterruptedException -> {
                    Thread.currentThread().interrupt()
                    WineVortekGuestProbeStatus.INTERNAL_ERROR
                }
                assetsReady -> WineVortekGuestProbeStatus.START_FAILED
                else -> WineVortekGuestProbeStatus.ASSET_INVALID
            }
            rejected(
                status,
                error.javaClass.simpleName,
            )
        } finally {
            session?.let(::deleteTreeNoFollow)
        }
    }

    internal fun evaluate(
        finished: Boolean,
        exitCode: Int?,
        output: String,
        serverState: WineVortekDiagnosticState,
    ): WineVortekGuestProbeResult = when {
        !finished -> rejected(WineVortekGuestProbeStatus.TIMED_OUT, "fixture timed out", output = output)
        exitCode != 0 -> rejected(
            WineVortekGuestProbeStatus.NONZERO_EXIT,
            "fixture exited with $exitCode",
            exitCode,
            output,
        )
        SUCCESS_MARKER !in output || FRAME_MARKER !in output ||
            "rgba=51,102,204,255" !in output -> rejected(
            WineVortekGuestProbeStatus.SUCCESS_MARKER_MISSING,
            "fixture context/frame success marker missing",
            exitCode,
            output,
        )
        serverState != WineVortekDiagnosticState.COMPLETED -> rejected(
            WineVortekGuestProbeStatus.HOST_COMPLETION_MISSING,
            "host state is ${serverState.name}",
            exitCode,
            output,
        )
        else -> WineVortekGuestProbeResult(
            WineVortekGuestProbeStatus.PASSED,
            "Box64 guest presented the exact Vortek diagnostic frame",
            exitCode,
            output.take(MAX_OUTPUT_BYTES),
        )
    }

    private fun extractAsset(
        context: Context,
        assetName: String,
        target: Path,
        expectedSha256: String,
    ) {
        require(Regex("^[0-9a-f]{64}$").matches(expectedSha256))
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        context.assets.open(assetName).use { input ->
            Files.newOutputStream(
                target,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            ).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_ASSET_BYTES) throw IllegalStateException("fixture asset too large")
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != expectedSha256) throw IllegalStateException("fixture asset digest mismatch")
    }

    private fun awaitCompletion(server: WineVortekDiagnosticServer): WineVortekDiagnosticState {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(COMPLETION_WAIT_MILLIS)
        var state = server.state()
        while (state == WineVortekDiagnosticState.CONTEXT_ACTIVE && System.nanoTime() < deadline) {
            Thread.sleep(10)
            state = server.state()
        }
        return state
    }

    private fun drainBounded(process: Process, output: ByteArrayOutputStream) {
        runCatching {
            process.inputStream.use { input ->
                val buffer = ByteArray(8 * 1024)
                var retained = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    val keep = (MAX_OUTPUT_BYTES - retained).coerceAtLeast(0).coerceAtMost(count)
                    if (keep > 0) {
                        output.write(buffer, 0, keep)
                        retained += keep
                    }
                }
            }
        }
    }

    private fun terminate(process: Process) {
        runCatching {
            process.destroy()
            if (!process.waitFor(STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                process.waitFor(STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun deleteTreeNoFollow(root: Path) {
        runCatching {
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.deleteIfExists(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                        Files.deleteIfExists(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        }
    }

    private fun rejected(
        status: WineVortekGuestProbeStatus,
        detail: String,
        exitCode: Int? = null,
        output: String = "",
    ) = WineVortekGuestProbeResult(
        status,
        detail.take(256),
        exitCode,
        output.take(MAX_OUTPUT_BYTES),
    )
}
