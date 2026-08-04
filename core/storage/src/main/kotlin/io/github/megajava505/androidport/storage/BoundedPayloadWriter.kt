package io.github.megajava505.androidport.storage

import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

data class PayloadCopyLimits(
    val maxEntries: Int = 25_000,
    val maxPathDepth: Int = 32,
    val maxFileBytes: Long = 4L * 1024 * 1024 * 1024,
    val maxTotalBytes: Long = 32L * 1024 * 1024 * 1024,
)

data class PayloadCopyReport(
    val files: Int,
    val directories: Int,
    val bytes: Long,
)

class PayloadCopyException(message: String) : IOException(message)

class BoundedPayloadWriter(
    destination: Path,
    private val limits: PayloadCopyLimits = PayloadCopyLimits(),
) {
    private val root = destination.toAbsolutePath().normalize()
    private val seenPaths = hashSetOf<String>()
    private var entryCount = 0
    private var fileCount = 0
    private var directoryCount = 0
    private var copiedBytes = 0L

    init {
        require(limits.maxEntries > 0)
        require(limits.maxPathDepth > 0)
        require(limits.maxFileBytes > 0)
        require(limits.maxTotalBytes > 0)
        Files.createDirectories(root)
    }

    fun addDirectory(relativePath: String) {
        val target = reserve(relativePath)
        Files.createDirectories(target)
        directoryCount += 1
    }

    fun addFile(relativePath: String, declaredSize: Long? = null, input: () -> InputStream) {
        if (declaredSize != null && declaredSize < 0) {
            throw PayloadCopyException("negative declared size for $relativePath")
        }
        if (declaredSize != null && declaredSize > limits.maxFileBytes) {
            throw PayloadCopyException("file exceeds the per-file limit: $relativePath")
        }
        if (declaredSize != null && copiedBytes > limits.maxTotalBytes - declaredSize) {
            throw PayloadCopyException("payload exceeds the total byte limit")
        }

        val target = reserve(relativePath)
        Files.createDirectories(target.parent)
        try {
            input().use { source ->
                Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var fileBytes = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        if (fileBytes > limits.maxFileBytes - count) {
                            throw PayloadCopyException("file exceeds the per-file limit: $relativePath")
                        }
                        if (copiedBytes > limits.maxTotalBytes - count) {
                            throw PayloadCopyException("payload exceeds the total byte limit")
                        }
                        output.write(buffer, 0, count)
                        fileBytes += count
                        copiedBytes += count
                    }
                    if (declaredSize != null && fileBytes != declaredSize) {
                        throw PayloadCopyException(
                            "declared size changed while copying $relativePath: expected $declaredSize, got $fileBytes",
                        )
                    }
                }
            }
            fileCount += 1
        } catch (error: Throwable) {
            Files.deleteIfExists(target)
            throw error
        }
    }

    fun report(): PayloadCopyReport = PayloadCopyReport(
        files = fileCount,
        directories = directoryCount,
        bytes = copiedBytes,
    )

    private fun reserve(relativePath: String): Path {
        val normalized = when (val result = SafeRelativePath.normalize(relativePath)) {
            is PathResult.Valid -> result.path
            is PathResult.Invalid -> throw PayloadCopyException("unsafe path $relativePath: ${result.reason}")
        }
        val depth = normalized.count { it == '/' } + 1
        if (depth > limits.maxPathDepth) {
            throw PayloadCopyException("path exceeds the depth limit: $normalized")
        }
        entryCount += 1
        if (entryCount > limits.maxEntries) {
            throw PayloadCopyException("payload contains more than ${limits.maxEntries} entries")
        }
        if (!seenPaths.add(normalized.lowercase(Locale.ROOT))) {
            throw PayloadCopyException("duplicate path ignoring case: $normalized")
        }

        val target = root.resolve(normalized).normalize()
        if (target == root || !target.startsWith(root)) {
            throw PayloadCopyException("path leaves the destination: $normalized")
        }
        return target
    }
}
