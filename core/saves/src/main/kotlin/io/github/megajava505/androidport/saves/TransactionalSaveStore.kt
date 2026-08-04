package io.github.megajava505.androidport.saves

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Comparator
import java.util.Locale
import java.util.UUID

class TransactionalSaveStore(
    activeRoot: Path,
    snapshotsRoot: Path,
    private val limits: SaveSnapshotLimits = SaveSnapshotLimits(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val activeRoot = activeRoot.toAbsolutePath().normalize()
    private val snapshotsRoot = snapshotsRoot.toAbsolutePath().normalize()

    init {
        require(this.activeRoot != this.snapshotsRoot)
        require(!this.activeRoot.startsWith(this.snapshotsRoot))
        require(!this.snapshotsRoot.startsWith(this.activeRoot))
        Files.createDirectories(this.activeRoot)
        Files.createDirectories(this.snapshotsRoot)
    }

    fun activeDirectory(gameId: String, buildId: String): Path =
        activePath(gameId, buildId).also(Files::createDirectories)

    fun createSnapshot(gameId: String, buildId: String): SaveSnapshot {
        val source = activePath(gameId, buildId)
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("active save namespace does not exist")
        }
        val snapshotId = UUID.randomUUID().toString()
        val parent = snapshotParent(gameId, buildId)
        Files.createDirectories(parent)
        val target = parent.resolve(snapshotId).normalize()
        val staging = parent.resolve(".$snapshotId.staging").normalize()
        ensureChild(staging, parent)
        Files.createDirectory(staging)
        try {
            val content = staging.resolve(CONTENT_DIRECTORY)
            val summary = copyTree(source, content)
            val snapshot = SaveSnapshot(
                snapshotId = snapshotId,
                gameId = gameId,
                buildId = buildId,
                createdAtEpochMillis = clock(),
                fileCount = summary.fileCount,
                totalBytes = summary.totalBytes,
                contentSha256 = summary.sha256,
                directory = target,
            )
            SaveSnapshotCodec.write(staging.resolve(METADATA_FILE), snapshot)
            moveIntoPlace(staging, target)
            return snapshot
        } catch (error: Throwable) {
            deleteTree(staging, parent)
            throw error
        }
    }

    fun listSnapshots(gameId: String, buildId: String): List<SaveSnapshot> {
        val parent = snapshotParent(gameId, buildId)
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        val snapshots = mutableListOf<SaveSnapshot>()
        Files.list(parent).use { paths ->
            paths.filter { path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) }
                .forEach { path ->
                    runCatching { loadSnapshot(gameId, buildId, path.fileName.toString()) }
                        .getOrNull()
                        ?.let(snapshots::add)
                }
        }
        return snapshots.sortedByDescending(SaveSnapshot::createdAtEpochMillis)
    }

    fun loadSnapshot(gameId: String, buildId: String, snapshotId: String): SaveSnapshot? {
        val directory = snapshotPath(gameId, buildId, snapshotId)
        val metadata = directory.resolve(METADATA_FILE)
        if (!Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS)) return null
        val snapshot = SaveSnapshotCodec.read(metadata, directory)
        validateMetadata(snapshot, gameId, buildId, snapshotId)
        return snapshot
    }

    fun verifySnapshot(snapshot: SaveSnapshot): SaveSnapshotVerification {
        return try {
            val expected = loadSnapshot(snapshot.gameId, snapshot.buildId, snapshot.snapshotId)
                ?: return SaveSnapshotVerification(false, "snapshot metadata is missing")
            if (expected != snapshot) return SaveSnapshotVerification(false, "snapshot metadata changed")
            val summary = digestTree(snapshot.directory.resolve(CONTENT_DIRECTORY))
            when {
                summary.fileCount != snapshot.fileCount -> SaveSnapshotVerification(false, "file count changed")
                summary.totalBytes != snapshot.totalBytes -> SaveSnapshotVerification(false, "total size changed")
                !constantTimeEquals(summary.sha256, snapshot.contentSha256) ->
                    SaveSnapshotVerification(false, "content digest changed")
                else -> SaveSnapshotVerification(true)
            }
        } catch (error: IOException) {
            SaveSnapshotVerification(false, error.message ?: "snapshot verification failed")
        }
    }

    fun restoreSnapshot(snapshot: SaveSnapshot) {
        val verified = verifySnapshot(snapshot)
        if (!verified.valid) throw IOException(verified.reason ?: "snapshot is invalid")

        val target = activePath(snapshot.gameId, snapshot.buildId)
        val parent = target.parent
        Files.createDirectories(parent)
        val operationId = UUID.randomUUID().toString()
        val staging = parent.resolve(".${snapshot.buildId}.restore-$operationId").normalize()
        val backup = parent.resolve(".${snapshot.buildId}.backup-$operationId").normalize()
        ensureChild(staging, parent)
        ensureChild(backup, parent)
        try {
            val copied = copyTree(snapshot.directory.resolve(CONTENT_DIRECTORY), staging)
            if (
                copied.fileCount != snapshot.fileCount ||
                copied.totalBytes != snapshot.totalBytes ||
                !constantTimeEquals(copied.sha256, snapshot.contentSha256)
            ) {
                throw IOException("snapshot changed during restore")
            }
            val hadActive = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
            if (hadActive) moveIntoPlace(target, backup)
            try {
                moveIntoPlace(staging, target)
            } catch (error: Throwable) {
                if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS) && !Files.exists(target)) {
                    moveIntoPlace(backup, target)
                }
                throw error
            }
            if (hadActive) runCatching { deleteTree(backup, parent) }
        } catch (error: Throwable) {
            deleteTree(staging, parent)
            throw error
        }
    }

    fun deleteSnapshot(gameId: String, buildId: String, snapshotId: String): Boolean {
        val target = snapshotPath(gameId, buildId, snapshotId)
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return false
        deleteTree(target, target.parent)
        return true
    }

    private fun activePath(gameId: String, buildId: String): Path {
        validateIds(gameId, buildId)
        return activeRoot.resolve(gameId).resolve(buildId).normalize().also { ensureChild(it, activeRoot) }
    }

    private fun snapshotParent(gameId: String, buildId: String): Path {
        validateIds(gameId, buildId)
        return snapshotsRoot.resolve(gameId).resolve(buildId).normalize().also { ensureChild(it, snapshotsRoot) }
    }

    private fun snapshotPath(gameId: String, buildId: String, snapshotId: String): Path {
        require(SNAPSHOT_ID.matches(snapshotId)) { "invalid snapshot ID" }
        val parent = snapshotParent(gameId, buildId)
        return parent.resolve(snapshotId).normalize().also { ensureChild(it, parent) }
    }

    private fun validateIds(gameId: String, buildId: String) {
        require(ID.matches(gameId)) { "invalid game ID" }
        require(BUILD_ID.matches(buildId)) { "invalid build ID" }
    }

    private fun validateMetadata(snapshot: SaveSnapshot, gameId: String, buildId: String, snapshotId: String) {
        if (
            snapshot.gameId != gameId || snapshot.buildId != buildId || snapshot.snapshotId != snapshotId ||
            snapshot.createdAtEpochMillis < 0 || snapshot.fileCount !in 0..limits.maxFiles ||
            snapshot.totalBytes !in 0..limits.maxTotalBytes || !SHA256.matches(snapshot.contentSha256)
        ) {
            throw IOException("invalid save snapshot metadata values")
        }
    }

    private fun copyTree(source: Path, destination: Path): TreeSummary {
        Files.createDirectory(destination)
        return inspectTree(source) { file, relative, digest ->
            val target = destination.resolve(relative).normalize()
            ensureChild(target, destination)
            Files.createDirectories(target.parent)
            var copied = 0L
            Files.newInputStream(file, StandardOpenOption.READ).use { input ->
                Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            copied += read
                        }
                    }
                }
            }
            copied
        }
    }

    private fun digestTree(source: Path): TreeSummary = inspectTree(source) { file, _, digest ->
        var consumed = 0L
        Files.newInputStream(file, StandardOpenOption.READ).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    digest.update(buffer, 0, read)
                    consumed += read
                }
            }
        }
        consumed
    }

    private fun inspectTree(
        source: Path,
        consume: (file: Path, relative: Path, digest: MessageDigest) -> Long,
    ): TreeSummary {
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(source)) {
            throw IOException("save namespace is not a regular directory")
        }
        val files = mutableListOf<Pair<String, Path>>()
        Files.walk(source, limits.maxDepth + 1).use { paths ->
            paths.forEach { path ->
                if (path == source) return@forEach
                val relative = source.relativize(path)
                if (relative.nameCount > limits.maxDepth) throw IOException("save path depth exceeds limit")
                val attributes = Files.readAttributes(
                    path,
                    BasicFileAttributes::class.java,
                    LinkOption.NOFOLLOW_LINKS,
                )
                if (attributes.isSymbolicLink || (!attributes.isDirectory && !attributes.isRegularFile)) {
                    throw IOException("save namespace contains an unsupported file type")
                }
                if (attributes.isRegularFile) {
                    val wirePath = relative.joinToString("/") { it.toString() }
                    files += wirePath to path
                }
            }
        }
        files.sortBy(Pair<String, Path>::first)
        if (files.size > limits.maxFiles) throw IOException("save file count exceeds limit")
        if (files.map { it.first.lowercase(Locale.ROOT) }.distinct().size != files.size) {
            throw IOException("save namespace has case-colliding paths")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        digest.putString(DIGEST_DOMAIN)
        var totalBytes = 0L
        files.forEach { (wirePath, file) ->
            val size = Files.size(file)
            if (size !in 0..limits.maxFileBytes) throw IOException("save file exceeds size limit")
            totalBytes = try {
                Math.addExact(totalBytes, size)
            } catch (_: ArithmeticException) {
                throw IOException("save snapshot size overflow")
            }
            if (totalBytes > limits.maxTotalBytes) throw IOException("save snapshot exceeds total size limit")
            digest.putString(wirePath)
            digest.putLong(size)
            val consumed = consume(file, Path.of(wirePath), digest)
            if (consumed != size) throw IOException("save file changed while snapshotting")
        }
        return TreeSummary(files.size, totalBytes, digest.digest().toHex())
    }

    private fun moveIntoPlace(source: Path, target: Path) {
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
            throw IOException("refusing to delete outside the managed save namespace")
        }
        if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun ensureChild(target: Path, parent: Path) {
        if (target == parent || !target.startsWith(parent)) throw IOException("path escaped managed save storage")
    }

    private fun MessageDigest.putString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        update(ByteBuffer.allocate(Int.SIZE_BYTES).order(ByteOrder.BIG_ENDIAN).putInt(bytes.size).array())
        update(bytes)
    }

    private fun MessageDigest.putLong(value: Long) {
        update(ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.BIG_ENDIAN).putLong(value).array())
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }

    private fun constantTimeEquals(first: String, second: String): Boolean = MessageDigest.isEqual(
        first.toByteArray(Charsets.US_ASCII),
        second.toByteArray(Charsets.US_ASCII),
    )

    private data class TreeSummary(val fileCount: Int, val totalBytes: Long, val sha256: String)

    private companion object {
        const val CONTENT_DIRECTORY = "content"
        const val METADATA_FILE = "snapshot-v1.bin"
        const val DIGEST_DOMAIN = "android-port/save-snapshot/v1"
        val ID = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
        val BUILD_ID = Regex("^[0-9a-f]{64}$")
        val SNAPSHOT_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
        val SHA256 = Regex("^[0-9a-f]{64}$")
    }
}
