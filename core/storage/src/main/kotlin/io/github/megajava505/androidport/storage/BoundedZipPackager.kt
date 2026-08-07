package io.github.megajava505.androidport.storage

import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Comparator
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ZipPackageLimits(
    val maxFiles: Int = 25_000,
    val maxPathDepth: Int = 32,
    val maxFileBytes: Long = 4L * 1024 * 1024 * 1024,
    val maxTotalBytes: Long = 32L * 1024 * 1024 * 1024,
)

data class ZipPackageReport(
    val files: Int,
    val bytes: Long,
)

class ZipPackageException(message: String) : IOException(message)

/** Creates a bounded, transactional ZIP from a prepared game directory. */
class BoundedZipPackager(
    private val limits: ZipPackageLimits = ZipPackageLimits(),
) {
    init {
        require(limits.maxFiles > 0)
        require(limits.maxPathDepth > 0)
        require(limits.maxFileBytes > 0)
        require(limits.maxTotalBytes > 0)
    }

    fun packageDirectory(
        source: Path,
        destination: Path,
        requiredFiles: Set<String> = emptySet(),
        stripPrefix: String = "",
    ): ZipPackageReport {
        val root = source.toAbsolutePath().normalize()
        if (!isDirectory(root)) throw ZipPackageException("source is not a regular directory")
        val target = destination.toAbsolutePath().normalize()
        val parent = target.parent ?: throw ZipPackageException("destination has no parent")
        Files.createDirectories(parent)

        val prefix = normalizePrefix(stripPrefix)
        val required = requiredFiles.mapTo(linkedSetOf()) { normalizeRequired(it) }
        val files = collectFiles(root, prefix)
        if (!required.all { requiredPath -> files.any { it.archivePath == requiredPath } }) {
            throw ZipPackageException("required file is missing from the package")
        }
        if (files.size > limits.maxFiles) {
            throw ZipPackageException("package contains more than ${limits.maxFiles} files")
        }

        val staging = parent.resolve(".${target.fileName}.staging-${UUID.randomUUID()}").normalize()
        check(staging.startsWith(parent) && staging != parent)
        try {
            var totalBytes = 0L
            Files.newOutputStream(staging, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).buffered().use { raw ->
                ZipOutputStream(raw).use { zip ->
                    files.forEach { file ->
                        val size = Files.size(file.sourcePath)
                        if (size > limits.maxFileBytes || totalBytes > limits.maxTotalBytes - size) {
                            throw ZipPackageException("package exceeds the configured size limit")
                        }
                        val entry = ZipEntry(file.archivePath).apply { time = 0L }
                        zip.putNextEntry(entry)
                        Files.newInputStream(file.sourcePath, StandardOpenOption.READ).use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var fileBytes = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                if (fileBytes > limits.maxFileBytes - read || totalBytes > limits.maxTotalBytes - read) {
                                    throw ZipPackageException("package exceeds the configured size limit")
                                }
                                zip.write(buffer, 0, read)
                                fileBytes += read
                                totalBytes += read
                            }
                            if (fileBytes != size) {
                                throw ZipPackageException("source changed while packaging ${file.archivePath}")
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }
            moveIntoPlace(staging, target)
            return ZipPackageReport(files.size, totalBytes)
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    private fun collectFiles(root: Path, prefix: String): List<PackageFile> {
        val result = mutableListOf<PackageFile>()
        val seen = hashSetOf<String>()
        Files.walk(root).use { paths ->
            paths.filter { path ->
                isRegularFile(path) && !Files.isSymbolicLink(path)
            }.forEach { path ->
                val relative = root.relativize(path).toString().replace('\\', '/')
                val archivePath = when {
                    prefix.isEmpty() -> relative
                    relative == prefix -> return@forEach
                    relative.startsWith("$prefix/") -> relative.removePrefix("$prefix/")
                    else -> return@forEach
                }
                val normalized = when (val resultPath = SafeRelativePath.normalize(archivePath)) {
                    is PathResult.Valid -> resultPath.path
                    is PathResult.Invalid -> throw ZipPackageException("unsafe package path $archivePath")
                }
                val depth = normalized.count { it == '/' } + 1
                if (depth > limits.maxPathDepth) {
                    throw ZipPackageException("package path exceeds the depth limit: $normalized")
                }
                if (!seen.add(normalized.lowercase(Locale.ROOT))) {
                    throw ZipPackageException("duplicate package path ignoring case: $normalized")
                }
                result += PackageFile(path, normalized)
            }
        }
        return result.sortedBy(PackageFile::archivePath)
    }

    private fun normalizePrefix(value: String): String {
        if (value.isBlank()) return ""
        return when (val result = SafeRelativePath.normalize(value.trimEnd('/'))) {
            is PathResult.Valid -> result.path
            is PathResult.Invalid -> throw ZipPackageException("unsafe package prefix")
        }
    }

    private fun normalizeRequired(value: String): String = when (val result = SafeRelativePath.normalize(value)) {
        is PathResult.Valid -> result.path
        is PathResult.Invalid -> throw ZipPackageException("unsafe required package path")
    }

    private fun moveIntoPlace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun isDirectory(path: Path): Boolean =
        Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)

    private fun isRegularFile(path: Path): Boolean = Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)

    private data class PackageFile(val sourcePath: Path, val archivePath: String)
}
