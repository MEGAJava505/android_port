package io.github.megajava505.androidport.runtimemkxp

import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Comparator
import java.util.Locale
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal data class MkxpSaveLimits(
    val maxFiles: Int = 10_000,
    val maxDirectories: Int = 10_000,
    val maxTotalBytes: Long = 1L shl 30,
    val maxFileBytes: Long = 256L shl 20,
    val maxDepth: Int = 32,
) {
    init {
        require(maxFiles > 0)
        require(maxDirectories > 0)
        require(maxTotalBytes > 0)
        require(maxFileBytes in 1..maxTotalBytes)
        require(maxDepth in 1..64)
    }
}

internal data class MkxpSaveTransfer(
    val fileCount: Int,
    val totalBytes: Long,
    val relativeFiles: List<String>,
)

internal enum class MkxpSavePathKind { FILE, DIRECTORY }

internal data class MkxpReportedSavePath(
    val relativePath: String,
    val kind: MkxpSavePathKind,
)

internal class MkxpSaveSpec private constructor(
    val generation: RgssGeneration,
    val configuredPaths: List<String>,
) {
    val usesConfiguredPaths: Boolean get() = configuredPaths.isNotEmpty()

    fun reportedPaths(gameRoot: Path?): List<MkxpReportedSavePath> {
        if (usesConfiguredPaths) {
            return configuredPaths.map { relative ->
                val resolved = gameRoot?.resolve(relative)?.normalize()
                val kind = when {
                    resolved != null && Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS) -> MkxpSavePathKind.FILE
                    resolved != null && Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS) -> MkxpSavePathKind.DIRECTORY
                    relative.substringAfterLast('/').contains('.') -> MkxpSavePathKind.FILE
                    else -> MkxpSavePathKind.DIRECTORY
                }
                MkxpReportedSavePath(relative, kind)
            }
        }

        val discovered = gameRoot?.takeIf { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
            ?.let { root ->
                Files.list(root).use { entries ->
                    entries
                        .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                        .map { it.fileName.toString() }
                        .filter(::matchesDefaultFile)
                        .sorted(String.CASE_INSENSITIVE_ORDER)
                        .map { MkxpReportedSavePath(it, MkxpSavePathKind.FILE) }
                        .toList()
                }
            }
            .orEmpty()
        return discovered + MkxpReportedSavePath(DEFAULT_SAVE_DIRECTORY, MkxpSavePathKind.DIRECTORY)
    }

    internal fun matchesDefaultFile(fileName: String): Boolean = defaultSaveFile.matches(fileName)

    private val defaultSaveFile = Regex(
        "^Save.*\\.${when (generation) {
            RgssGeneration.RGSS1 -> "rxdata"
            RgssGeneration.RGSS2 -> "rvdata"
            RgssGeneration.RGSS3 -> "rvdata2"
        }}$",
        RegexOption.IGNORE_CASE,
    )

    companion object {
        private const val MANAGED_CONFIG = ".android-port-mkxp.json"
        internal const val DEFAULT_SAVE_DIRECTORY = "Save"

        fun create(generation: RgssGeneration, configuredPaths: List<String>): MkxpSaveSpec {
            val canonical = configuredPaths.map { raw ->
                when (val result = SafeRelativePath.normalize(raw)) {
                    is PathResult.Valid -> result.path.also {
                        require(it == raw) { "save path is not canonical: $raw" }
                        require(!it.equals(MANAGED_CONFIG, ignoreCase = true)) {
                            "save path targets the managed MKXP configuration"
                        }
                    }
                    is PathResult.Invalid -> throw IllegalArgumentException("unsafe save path: ${result.reason}")
                }
            }
            require(canonical.distinctBy { it.lowercase(Locale.ROOT) }.size == canonical.size) {
                "save paths collide ignoring case"
            }
            return MkxpSaveSpec(generation, canonical)
        }
    }
}

/**
 * Moves only declared RGSS save data between an ephemeral game tree and an app-owned namespace.
 * The persistent namespace layout intentionally matches core:saves active/gameId/buildId storage.
 */
internal class MkxpSavePersistence(
    persistentRoot: Path,
    private val limits: MkxpSaveLimits = MkxpSaveLimits(),
) {
    private val persistentRoot = persistentRoot.toAbsolutePath().normalize()
    private val namespaceLockPath = this.persistentRoot.resolveSibling(".active.lock")
    private val processNamespaceLock = ReentrantLock()

    init {
        Files.createDirectories(this.persistentRoot)
        requireDirectory(this.persistentRoot, "persistent save root")
    }

    fun restore(
        gameId: String,
        buildId: String,
        gameRoot: Path,
        spec: MkxpSaveSpec,
    ): MkxpSaveTransfer = withNamespaceLock {
        val source = namespace(gameId, buildId)
        if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS)) return@withNamespaceLock EMPTY_TRANSFER
        requireDirectory(source, "persistent save namespace")
        val destination = checkedGameRoot(gameRoot)
        val selected = collect(source, spec)
        copyIntoExisting(selected, destination)
        selected.transfer()
    }

    fun persist(
        gameId: String,
        buildId: String,
        gameRoot: Path,
        spec: MkxpSaveSpec,
    ): MkxpSaveTransfer = withNamespaceLock {
        val source = checkedGameRoot(gameRoot)
        val selected = collect(source, spec)
        val target = namespace(gameId, buildId)
        val parent = target.parent
        createManagedDirectories(parent)
        val operationId = UUID.randomUUID().toString()
        val staging = parent.resolve(".$buildId.staging-$operationId").normalize()
        val backup = parent.resolve(".$buildId.backup-$operationId").normalize()
        ensureChild(staging, parent)
        ensureChild(backup, parent)
        Files.createDirectory(staging)
        var backedUp = false
        try {
            copyIntoEmpty(selected, staging)
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                requireDirectory(target, "persistent save namespace")
                moveIntoPlace(target, backup)
                backedUp = true
            }
            try {
                moveIntoPlace(staging, target)
            } catch (error: Throwable) {
                if (backedUp && Files.exists(backup, LinkOption.NOFOLLOW_LINKS) &&
                    !Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                ) {
                    moveIntoPlace(backup, target)
                    backedUp = false
                }
                throw error
            }
            if (backedUp) runCatching { deleteManagedTree(backup, parent) }
            return@withNamespaceLock selected.transfer()
        } catch (error: Throwable) {
            runCatching { deleteManagedTree(staging, parent) }
            if (backedUp && Files.exists(backup, LinkOption.NOFOLLOW_LINKS) &&
                !Files.exists(target, LinkOption.NOFOLLOW_LINKS)
            ) {
                runCatching { moveIntoPlace(backup, target) }
            }
            throw error
        }
    }

    private fun collect(root: Path, spec: MkxpSaveSpec): SelectedTree {
        requireDirectory(root, "save source")
        val collector = SelectionCollector(root)
        if (spec.usesConfiguredPaths) {
            spec.configuredPaths.forEach { relative ->
                val entry = root.resolve(relative).normalize()
                ensureChild(entry, root)
                if (Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) collector.addTree(entry)
            }
        } else {
            Files.list(root).use { entries ->
                entries.forEach { entry ->
                    val name = entry.fileName.toString()
                    if (name == MkxpSaveSpec.DEFAULT_SAVE_DIRECTORY || spec.matchesDefaultFile(name)) {
                        collector.addTree(entry)
                    }
                }
            }
        }
        return collector.finish()
    }

    private fun copyIntoEmpty(selected: SelectedTree, destination: Path) {
        selected.directories.forEach { relative ->
            val target = destination.resolve(relative).normalize()
            ensureChild(target, destination)
            Files.createDirectories(target)
        }
        selected.files.forEach { file ->
            val target = destination.resolve(file.relativePath).normalize()
            ensureChild(target, destination)
            Files.createDirectories(target.parent)
            copyExact(file.source, target, file.size, replace = false)
        }
    }

    private fun copyIntoExisting(selected: SelectedTree, destination: Path) {
        selected.directories.forEach { relative -> ensureDestinationDirectory(destination, relative) }
        selected.files.forEach { file ->
            val target = destination.resolve(file.relativePath).normalize()
            ensureChild(target, destination)
            ensureDestinationDirectory(destination, file.relativePath.substringBeforeLast('/', ""))
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                val attributes = Files.readAttributes(
                    target,
                    BasicFileAttributes::class.java,
                    LinkOption.NOFOLLOW_LINKS,
                )
                if (!attributes.isRegularFile || attributes.isSymbolicLink) {
                    throw IOException("save restore target is not a regular file: ${file.relativePath}")
                }
            }
            val temporary = target.parent.resolve(".${target.fileName}.restore-${UUID.randomUUID()}").normalize()
            ensureChild(temporary, destination)
            try {
                copyExact(file.source, temporary, file.size, replace = false)
                moveReplacing(temporary, target)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

    private fun copyExact(source: Path, target: Path, expectedSize: Long, replace: Boolean) {
        val options = buildList {
            add(StandardOpenOption.WRITE)
            add(if (replace) StandardOpenOption.CREATE else StandardOpenOption.CREATE_NEW)
            if (replace) add(StandardOpenOption.TRUNCATE_EXISTING)
        }.toTypedArray()
        var copied = 0L
        Files.newInputStream(source, StandardOpenOption.READ).use { input ->
            Files.newOutputStream(target, *options).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        copied = Math.addExact(copied, read.toLong())
                        if (copied > expectedSize || copied > limits.maxFileBytes) {
                            throw IOException("save file changed or exceeded its limit while copying")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
        if (copied != expectedSize) throw IOException("save file changed while copying")
    }

    private fun ensureDestinationDirectory(root: Path, relative: String) {
        if (relative.isEmpty()) return
        var current = root
        relative.split('/').forEach { segment ->
            current = current.resolve(segment).normalize()
            ensureChild(current, root)
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                requireDirectory(current, "save restore directory")
            } else {
                Files.createDirectory(current)
            }
        }
    }

    private fun checkedGameRoot(gameRoot: Path): Path {
        val normalized = gameRoot.toAbsolutePath().normalize()
        requireDirectory(normalized, "materialized game root")
        if (normalized.startsWith(persistentRoot) || persistentRoot.startsWith(normalized)) {
            throw IOException("game workspace overlaps persistent save storage")
        }
        return normalized
    }

    private fun namespace(gameId: String, buildId: String): Path {
        require(GAME_ID.matches(gameId)) { "invalid game ID" }
        require(BUILD_ID.matches(buildId)) { "invalid build ID" }
        return persistentRoot.resolve(gameId).resolve(buildId).normalize().also {
            ensureChild(it, persistentRoot)
        }
    }

    private fun createManagedDirectories(directory: Path) {
        val relative = persistentRoot.relativize(directory)
        var current = persistentRoot
        relative.forEach { segment ->
            current = current.resolve(segment).normalize()
            ensureChild(current, persistentRoot)
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                requireDirectory(current, "persistent save directory")
            } else {
                Files.createDirectory(current)
            }
        }
    }

    private fun requireDirectory(path: Path, description: String) {
        val attributes = Files.readAttributes(
            path,
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )
        if (!attributes.isDirectory || attributes.isSymbolicLink) throw IOException("$description is not a regular directory")
    }

    private fun moveIntoPlace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target)
        }
    }

    private fun <T> withNamespaceLock(operation: () -> T): T = processNamespaceLock.withLock {
        Files.createDirectories(namespaceLockPath.parent)
        FileChannel.open(
            namespaceLockPath,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        ).use { channel -> channel.lock().use { operation() } }
    }

    private fun moveReplacing(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun deleteManagedTree(target: Path, allowedParent: Path) {
        val normalized = target.toAbsolutePath().normalize()
        val parent = allowedParent.toAbsolutePath().normalize()
        if (normalized == parent || !normalized.startsWith(parent)) {
            throw IOException("refusing to delete outside managed save storage")
        }
        if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun ensureChild(target: Path, parent: Path) {
        if (target == parent || !target.startsWith(parent)) throw IOException("path escaped managed storage")
    }

    private inner class SelectionCollector(private val root: Path) {
        private val directories = linkedMapOf<String, String>()
        private val files = linkedMapOf<String, SelectedFile>()
        private val allPaths = linkedMapOf<String, Pair<String, String>>()
        private var totalBytes = 0L

        fun addTree(entry: Path) {
            val attributes = Files.readAttributes(
                entry,
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
            when {
                attributes.isSymbolicLink -> throw IOException("save selection contains a symbolic link")
                attributes.isRegularFile -> addFile(entry, attributes.size())
                attributes.isDirectory -> Files.walk(entry, limits.maxDepth + 1).use { paths ->
                    paths.forEach { path ->
                        val nested = Files.readAttributes(
                            path,
                            BasicFileAttributes::class.java,
                            LinkOption.NOFOLLOW_LINKS,
                        )
                        when {
                            nested.isSymbolicLink -> throw IOException("save selection contains a symbolic link")
                            nested.isDirectory -> addDirectory(path)
                            nested.isRegularFile -> addFile(path, nested.size())
                            else -> throw IOException("save selection contains an unsupported file type")
                        }
                    }
                }
                else -> throw IOException("save selection contains an unsupported file type")
            }
        }

        private fun addDirectory(path: Path) {
            val relative = wirePath(path)
            if (relative.isEmpty()) return
            if (relative.split('/').size > limits.maxDepth) throw IOException("save path depth exceeds limit")
            if (!claimPath(relative, "directory")) return
            directories[relative.lowercase(Locale.ROOT)] = relative
            if (directories.size > limits.maxDirectories) throw IOException("save directory count exceeds limit")
        }

        private fun addFile(path: Path, size: Long) {
            val relative = wirePath(path)
            if (relative.split('/').size > limits.maxDepth) throw IOException("save path depth exceeds limit")
            if (size !in 0..limits.maxFileBytes) throw IOException("save file exceeds size limit")
            if (!claimPath(relative, "file")) return
            totalBytes = try {
                Math.addExact(totalBytes, size)
            } catch (_: ArithmeticException) {
                throw IOException("save size overflow")
            }
            if (totalBytes > limits.maxTotalBytes) throw IOException("save data exceeds total size limit")
            files[relative.lowercase(Locale.ROOT)] = SelectedFile(relative, path, size)
            if (files.size > limits.maxFiles) throw IOException("save file count exceeds limit")
        }

        private fun wirePath(path: Path): String {
            val relative = root.relativize(path.normalize())
            val wire = relative.joinToString("/") { it.toString() }
            if (wire.isEmpty()) return wire
            return when (val result = SafeRelativePath.normalize(wire)) {
                is PathResult.Valid -> result.path.takeIf { it == wire }
                    ?: throw IOException("save path is not canonical")
                is PathResult.Invalid -> throw IOException("unsafe save path: ${result.reason}")
            }
        }

        private fun claimPath(relative: String, kind: String): Boolean {
            val key = relative.lowercase(Locale.ROOT)
            val previous = allPaths[key]
            if (previous != null) {
                if (previous.first != relative || previous.second != kind) {
                    throw IOException("save paths collide ignoring case or type")
                }
                return false
            }
            allPaths[key] = relative to kind
            return true
        }

        fun finish(): SelectedTree = SelectedTree(
            directories = directories.values.sortedWith(compareBy<String> { it.count { char -> char == '/' } }.thenBy { it }),
            files = files.values.sortedBy(SelectedFile::relativePath),
            totalBytes = totalBytes,
        )
    }

    private data class SelectedFile(val relativePath: String, val source: Path, val size: Long)

    private data class SelectedTree(
        val directories: List<String>,
        val files: List<SelectedFile>,
        val totalBytes: Long,
    ) {
        fun transfer() = MkxpSaveTransfer(files.size, totalBytes, files.map(SelectedFile::relativePath))
    }

    private companion object {
        val GAME_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val BUILD_ID = Regex("^[0-9a-f]{64}$")
        val EMPTY_TRANSFER = MkxpSaveTransfer(0, 0, emptyList())
    }
}
