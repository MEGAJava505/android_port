package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.detection.GameFingerprint
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Comparator
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

internal data class WinePrefixPaths(
    val namespaceRoot: Path,
    val prefix: Path,
    val home: Path,
    val temporary: Path,
    val logs: Path,
    val contentVersionId: String,
)

internal data class WinePrefixAcquireResult(
    val acquired: Boolean,
    val code: String,
    val detail: String,
    val lease: WinePrefixLease? = null,
)

internal class WinePrefixLease(
    val paths: WinePrefixPaths,
    private val fileLock: FileLock,
    private val channel: FileChannel,
    private val processPermit: Semaphore,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching(fileLock::release)
        runCatching(channel::close)
        processPermit.release()
    }
}

/** Persistent per-game/per-build prefix storage with a cross-process lease. */
internal class WinePrefixManager(root: Path) {
    private val root = root.toAbsolutePath().normalize()

    fun acquire(gameId: String, fingerprint: GameFingerprint): WinePrefixAcquireResult {
        if (!GAME_ID.matches(gameId) || !FINGERPRINT_ALGORITHM.matches(fingerprint.algorithm)) {
            return rejected("wine-prefix-identity-invalid", "game or fingerprint identity is invalid")
        }
        val version = FingerprintComputer.contentVersionId(fingerprint)
        return runCatching { acquireChecked(gameId, fingerprint.algorithm, version) }.getOrElse { error ->
            rejected("wine-prefix-io-error", error.javaClass.simpleName)
        }
    }

    private fun acquireChecked(
        gameId: String,
        fingerprintAlgorithm: String,
        contentVersionId: String,
    ): WinePrefixAcquireResult {
        prepareDirectory(root, "Wine prefix root")
        val gameRoot = root.resolve(gameId).normalize()
        ensureChild(gameRoot, root)
        prepareDirectory(gameRoot, "Wine game prefix root")

        val namespace = gameRoot.resolve(contentVersionId).normalize()
        val lockPath = gameRoot.resolve(".$contentVersionId.lock").normalize()
        ensureChild(namespace, gameRoot)
        ensureChild(lockPath, gameRoot)
        if (Files.isSymbolicLink(lockPath)) {
            return rejected("wine-prefix-lock-invalid", "prefix lock path is a symlink")
        }

        val processPermit = PROCESS_LOCKS.computeIfAbsent(lockPath) { Semaphore(1) }
        if (!processPermit.tryAcquire()) {
            return rejected("wine-prefix-busy", "this game build already has an active Wine session")
        }
        var channel: FileChannel? = null
        var fileLock: FileLock? = null
        try {
            channel = FileChannel.open(
                lockPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS,
            )
            fileLock = channel.tryLock()
            if (fileLock == null) {
                channel.close()
                processPermit.release()
                return rejected("wine-prefix-busy", "this game build already has an active Wine session")
            }

            val paths = if (Files.exists(namespace, LinkOption.NOFOLLOW_LINKS)) {
                verifyExisting(namespace, gameId, fingerprintAlgorithm, contentVersionId)
            } else {
                createNamespace(namespace, gameRoot, gameId, fingerprintAlgorithm, contentVersionId)
            }
            return WinePrefixAcquireResult(
                acquired = true,
                code = "wine-prefix-ready",
                detail = "isolated prefix lease acquired",
                lease = WinePrefixLease(paths, fileLock, channel, processPermit),
            )
        } catch (error: Exception) {
            runCatching { fileLock?.release() }
            runCatching { channel?.close() }
            processPermit.release()
            throw error
        }
    }

    private fun createNamespace(
        namespace: Path,
        gameRoot: Path,
        gameId: String,
        fingerprintAlgorithm: String,
        contentVersionId: String,
    ): WinePrefixPaths {
        val staging = gameRoot.resolve(".$contentVersionId.staging-${UUID.randomUUID()}").normalize()
        ensureChild(staging, gameRoot)
        Files.createDirectory(staging)
        try {
            val paths = paths(staging, contentVersionId)
            listOf(paths.prefix, paths.home, paths.temporary, paths.logs).forEach(Files::createDirectory)
            Files.write(
                staging.resolve(METADATA_FILE),
                metadata(gameId, fingerprintAlgorithm, contentVersionId).toByteArray(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW,
            )
            move(staging, namespace)
            return paths(namespace, contentVersionId)
        } catch (error: Exception) {
            deleteTree(staging, gameRoot)
            throw error
        }
    }

    private fun verifyExisting(
        namespace: Path,
        gameId: String,
        fingerprintAlgorithm: String,
        contentVersionId: String,
    ): WinePrefixPaths {
        prepareDirectory(namespace, "Wine prefix namespace")
        val paths = paths(namespace, contentVersionId)
        listOf(paths.prefix, paths.home, paths.temporary, paths.logs).forEach { directory ->
            prepareDirectory(directory, "Wine prefix subdirectory", create = false)
        }
        val metadata = namespace.resolve(METADATA_FILE)
        if (
            Files.isSymbolicLink(metadata) ||
            !Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS) ||
            Files.size(metadata) > MAX_METADATA_BYTES ||
            String(Files.readAllBytes(metadata), StandardCharsets.UTF_8) !=
            metadata(gameId, fingerprintAlgorithm, contentVersionId)
        ) {
            throw IOException("Wine prefix metadata does not match the requested game build")
        }
        return paths
    }

    private fun paths(namespace: Path, contentVersionId: String) = WinePrefixPaths(
        namespaceRoot = namespace,
        prefix = namespace.resolve("prefix"),
        home = namespace.resolve("home"),
        temporary = namespace.resolve("tmp"),
        logs = namespace.resolve("logs"),
        contentVersionId = contentVersionId,
    )

    private fun metadata(gameId: String, fingerprintAlgorithm: String, contentVersionId: String) = buildString {
        appendLine(METADATA_MAGIC)
        appendLine("gameId=$gameId")
        appendLine("fingerprintAlgorithm=$fingerprintAlgorithm")
        appendLine("contentVersionId=$contentVersionId")
    }

    private fun prepareDirectory(path: Path, label: String, create: Boolean = true) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!create) throw IOException("$label is missing")
            Files.createDirectories(path)
        }
        if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("$label must be a real directory")
        }
    }

    private fun move(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target)
        }
    }

    private fun deleteTree(target: Path, allowedParent: Path) {
        val normalized = target.toAbsolutePath().normalize()
        val parent = allowedParent.toAbsolutePath().normalize()
        if (normalized == parent || !normalized.startsWith(parent)) {
            throw IOException("refusing to clean outside Wine prefix staging")
        }
        if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun ensureChild(target: Path, parent: Path) {
        if (target == parent || !target.startsWith(parent)) throw IOException("Wine prefix path escaped storage")
    }

    private fun rejected(code: String, detail: String) = WinePrefixAcquireResult(
        acquired = false,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
    )

    private companion object {
        const val METADATA_MAGIC = "android-port-wine-prefix-v1"
        const val METADATA_FILE = "prefix.identity"
        const val MAX_METADATA_BYTES = 4096L
        const val MAX_DETAIL_LENGTH = 512
        val GAME_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val FINGERPRINT_ALGORITHM = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
        val PROCESS_LOCKS = ConcurrentHashMap<Path, Semaphore>()
    }
}
