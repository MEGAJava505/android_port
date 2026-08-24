package io.github.megajava505.androidport.saves

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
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
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class TransactionalSaveStore(
    activeRoot: Path,
    snapshotsRoot: Path,
    private val limits: SaveSnapshotLimits = SaveSnapshotLimits(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val activeRoot = activeRoot.toAbsolutePath().normalize()
    private val snapshotsRoot = snapshotsRoot.toAbsolutePath().normalize()
    private val activeLockPath = this.activeRoot.resolveSibling(".active.lock")
    private val processActiveLock = ReentrantLock()

    init {
        require(this.activeRoot != this.snapshotsRoot)
        require(!this.activeRoot.startsWith(this.snapshotsRoot))
        require(!this.snapshotsRoot.startsWith(this.activeRoot))
        Files.createDirectories(this.activeRoot)
        Files.createDirectories(this.snapshotsRoot)
    }

    fun activeDirectory(gameId: String, buildId: String): Path =
        activePath(gameId, buildId).also(Files::createDirectories)

    fun createSnapshot(gameId: String, buildId: String): SaveSnapshot = withActiveLock {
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
            return@withActiveLock snapshot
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

    fun restoreSnapshot(snapshot: SaveSnapshot) = withActiveLock {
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

    fun exportSnapshot(snapshot: SaveSnapshot, output: OutputStream) {
        val verified = verifySnapshot(snapshot)
        if (!verified.valid) throw IOException(verified.reason ?: "snapshot is invalid")
        val content = snapshot.directory.resolve(CONTENT_DIRECTORY)
        DataOutputStream(output.buffered()).use { archive ->
            archive.writeInt(ARCHIVE_MAGIC)
            archive.writeInt(ARCHIVE_VERSION)
            archive.writeUTF(snapshot.gameId)
            archive.writeUTF(snapshot.buildId)
            archive.writeInt(snapshot.fileCount)
            archive.writeLong(snapshot.totalBytes)
            archive.writeUTF(snapshot.contentSha256)
            val summary = inspectTree(content) { file, relative, digest ->
                val wirePath = relative.joinToString("/") { it.toString() }
                validateArchivePath(wirePath)
                val size = Files.size(file)
                archive.writeUTF(wirePath)
                archive.writeLong(size)
                copyAndDigest(file, archive, digest, size)
            }
            if (
                summary.fileCount != snapshot.fileCount || summary.totalBytes != snapshot.totalBytes ||
                !constantTimeEquals(summary.sha256, snapshot.contentSha256)
            ) {
                throw IOException("snapshot changed while exporting")
            }
        }
    }

    fun importSnapshot(gameId: String, buildId: String, input: InputStream): SaveSnapshot {
        validateIds(gameId, buildId)
        val snapshotId = UUID.randomUUID().toString()
        val parent = snapshotParent(gameId, buildId)
        Files.createDirectories(parent)
        val target = parent.resolve(snapshotId).normalize()
        val staging = parent.resolve(".$snapshotId.import-staging").normalize()
        ensureChild(target, parent)
        ensureChild(staging, parent)
        Files.createDirectory(staging)
        try {
            val content = staging.resolve(CONTENT_DIRECTORY)
            Files.createDirectory(content)
            val imported = readArchive(input, gameId, buildId, content)
            val snapshot = SaveSnapshot(
                snapshotId = snapshotId,
                gameId = gameId,
                buildId = buildId,
                createdAtEpochMillis = clock(),
                fileCount = imported.fileCount,
                totalBytes = imported.totalBytes,
                contentSha256 = imported.sha256,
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

    private fun readArchive(input: InputStream, expectedGameId: String, expectedBuildId: String, content: Path): TreeSummary {
        return DataInputStream(input.buffered()).use { archive ->
            if (archive.readInt() != ARCHIVE_MAGIC) throw IOException("invalid save archive magic")
            if (archive.readInt() != ARCHIVE_VERSION) throw IOException("unsupported save archive version")
            val gameId = archive.readUTF()
            val buildId = archive.readUTF()
            if (gameId != expectedGameId || buildId != expectedBuildId) {
                throw IOException("save archive identity does not match the selected game build")
            }
            val expectedFiles = archive.readInt()
            val expectedBytes = archive.readLong()
            val expectedSha256 = archive.readUTF()
            if (
                expectedFiles !in 0..limits.maxFiles || expectedBytes !in 0..limits.maxTotalBytes ||
                !SHA256.matches(expectedSha256)
            ) {
                throw IOException("invalid save archive summary")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            digest.putString(DIGEST_DOMAIN)
            val casePaths = CasePathNode()
            var previousPath: String? = null
            var totalBytes = 0L
            var metadataBytes = 0L
            repeat(expectedFiles) {
                val wirePath = archive.readUTF()
                validateArchivePath(wirePath)
                metadataBytes = Math.addExact(
                    metadataBytes,
                    wirePath.toByteArray(Charsets.UTF_8).size.toLong() + Long.SIZE_BYTES,
                )
                if (metadataBytes > MAX_ARCHIVE_METADATA_BYTES) {
                    throw IOException("save archive path metadata exceeds limit")
                }
                if (previousPath?.let { previous -> wirePath <= previous } == true) {
                    throw IOException("save archive paths are not in canonical order")
                }
                previousPath = wirePath
                claimCaseSafePath(wirePath, casePaths)

                val size = archive.readLong()
                if (size !in 0..limits.maxFileBytes) throw IOException("save archive file exceeds size limit")
                totalBytes = try {
                    Math.addExact(totalBytes, size)
                } catch (_: ArithmeticException) {
                    throw IOException("save archive size overflow")
                }
                if (totalBytes > limits.maxTotalBytes || totalBytes > expectedBytes) {
                    throw IOException("save archive exceeds total size limit")
                }

                val target = content.resolve(wirePath).normalize()
                ensureChild(target, content)
                Files.createDirectories(target.parent)
                digest.putString(wirePath)
                digest.putLong(size)
                Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                    copyExactArchiveBytes(archive, output, digest, size)
                }
            }
            if (totalBytes != expectedBytes) throw IOException("save archive total size does not match its header")
            if (archive.read() != -1) throw IOException("save archive contains trailing data")
            val actualSha256 = digest.digest().toHex()
            if (!constantTimeEquals(actualSha256, expectedSha256)) {
                throw IOException("save archive content digest does not match")
            }
            TreeSummary(expectedFiles, totalBytes, actualSha256)
        }
    }

    private fun validateArchivePath(path: String) {
        if (
            path.isBlank() || path.length > MAX_ARCHIVE_PATH_LENGTH || '\u0000' in path || '\\' in path ||
            path.startsWith('/') || DRIVE_PREFIX.containsMatchIn(path)
        ) {
            throw IOException("save archive contains an unsafe path")
        }
        val segments = path.split('/')
        if (
            segments.size > limits.maxDepth || segments.any { it.isEmpty() || it == "." || it == ".." } ||
            segments.any { it.length > MAX_ARCHIVE_SEGMENT_LENGTH }
        ) {
            throw IOException("save archive contains an unsafe path")
        }
    }

    private fun claimCaseSafePath(path: String, root: CasePathNode) {
        var current = root
        val segments = path.split('/')
        segments.forEachIndexed { index, segment ->
            if (current.isFile) throw IOException("save path uses a file as a directory")
            val key = segment.lowercase(Locale.ROOT)
            val existing = current.children[key]
            if (existing != null && existing.segment != segment) {
                throw IOException("save archive contains case-colliding paths")
            }
            val child = existing ?: CasePathChild(segment, CasePathNode()).also { current.children[key] = it }
            current = child.node
            if (index == segments.lastIndex) {
                if (current.children.isNotEmpty()) throw IOException("save path replaces a directory with a file")
                current.isFile = true
            }
        }
    }

    private fun copyAndDigest(
        source: Path,
        output: OutputStream,
        digest: MessageDigest,
        expectedSize: Long,
    ): Long {
        var copied = 0L
        Files.newInputStream(source, StandardOpenOption.READ).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    copied += read
                    if (copied > expectedSize) throw IOException("save file changed while exporting")
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                }
            }
        }
        if (copied != expectedSize) throw IOException("save file changed while exporting")
        return copied
    }

    private fun copyExactArchiveBytes(
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest,
        size: Long,
    ) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = size
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("truncated save archive")
            if (read == 0) continue
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            remaining -= read
        }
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
        val casePaths = CasePathNode()
        files.forEach { (wirePath, _) -> claimCaseSafePath(wirePath, casePaths) }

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

    private fun <T> withActiveLock(operation: () -> T): T = processActiveLock.withLock {
        Files.createDirectories(activeLockPath.parent)
        FileChannel.open(
            activeLockPath,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        ).use { channel -> channel.lock().use { operation() } }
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

    private data class CasePathChild(val segment: String, val node: CasePathNode)

    private class CasePathNode(
        val children: MutableMap<String, CasePathChild> = mutableMapOf(),
        var isFile: Boolean = false,
    )

    private companion object {
        const val CONTENT_DIRECTORY = "content"
        const val METADATA_FILE = "snapshot-v1.bin"
        const val DIGEST_DOMAIN = "android-port/save-snapshot/v1"
        const val ARCHIVE_MAGIC = 0x41505341
        const val ARCHIVE_VERSION = 1
        const val MAX_ARCHIVE_PATH_LENGTH = 4096
        const val MAX_ARCHIVE_SEGMENT_LENGTH = 255
        const val MAX_ARCHIVE_METADATA_BYTES = 64L * 1024 * 1024
        val DRIVE_PREFIX = Regex("^[A-Za-z]:")
        val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val BUILD_ID = Regex("^[0-9a-f]{64}$")
        val SNAPSHOT_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
        val SHA256 = Regex("^[0-9a-f]{64}$")
    }
}
