package io.github.megajava505.androidport.archives

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarFile
import org.apache.commons.compress.compressors.CompressorStreamFactory
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

enum class GameArchiveFormat {
    ZIP,
    SEVEN_Z,
    TAR,
}

enum class ArchiveEntryKind {
    FILE,
    DIRECTORY,
    UNSUPPORTED,
}

data class GameArchiveEntry(
    val ordinal: Int,
    val name: String,
    val kind: ArchiveEntryKind,
    val size: Long?,
)

interface GameArchive : Closeable {
    val format: GameArchiveFormat
    val entries: List<GameArchiveEntry>
    fun open(entry: GameArchiveEntry): InputStream
}

object GameArchiveContainer {
    fun open(
        archivePath: Path,
        temporaryDirectory: Path,
        fileNameHint: String = archivePath.fileName.toString(),
        maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
        maxExpandedTarBytes: Long = DEFAULT_MAX_EXPANDED_TAR_BYTES,
    ): GameArchive {
        require(maxArchiveBytes > 0)
        require(maxExpandedTarBytes > 0)
        val source = archivePath.toAbsolutePath().normalize()
        val sourceSize = Files.size(source)
        if (sourceSize > maxArchiveBytes) throw IOException("archive exceeds the compressed-size limit")
        val signature = readPrefix(source, SIGNATURE_BYTES)
        return when (detect(signature, fileNameHint)) {
            ContainerKind.ZIP -> ZipGameArchive(ZipFile(source.toFile()))
            ContainerKind.SEVEN_Z -> SevenZGameArchive(
                SevenZFile.builder()
                    .setPath(source)
                    .setMaxMemoryLimitKiB(SEVEN_Z_MEMORY_LIMIT_KIB)
                    .get(),
            )
            ContainerKind.TAR -> TarGameArchive(TarFile(source), null)
            ContainerKind.COMPRESSED_TAR -> {
                Files.createDirectories(temporaryDirectory)
                val expanded = Files.createTempFile(temporaryDirectory, "expanded-", ".tar")
                try {
                    expandCompressedTar(source, expanded, maxExpandedTarBytes)
                    TarGameArchive(TarFile(expanded), expanded)
                } catch (error: Throwable) {
                    Files.deleteIfExists(expanded)
                    throw error
                }
            }
        }
    }

    fun titleWithoutArchiveSuffix(fileName: String): String {
        val lower = fileName.lowercase(Locale.ROOT)
        val suffix = ARCHIVE_SUFFIXES.firstOrNull(lower::endsWith) ?: return fileName
        return fileName.dropLast(suffix.length).ifBlank { fileName }
    }

    private fun detect(signature: ByteArray, hint: String): ContainerKind {
        val lower = hint.lowercase(Locale.ROOT)
        return when {
            signature.startsWith(ZIP_LOCAL) || signature.startsWith(ZIP_EMPTY) -> ContainerKind.ZIP
            signature.startsWith(SEVEN_Z) -> ContainerKind.SEVEN_Z
            signature.startsWith(GZIP) || signature.startsWith(XZ) || signature.startsWith(BZIP2) ->
                ContainerKind.COMPRESSED_TAR
            signature.hasTarMagic() -> ContainerKind.TAR
            lower.endsWith(".zip") -> ContainerKind.ZIP
            lower.endsWith(".7z") -> ContainerKind.SEVEN_Z
            COMPRESSED_TAR_SUFFIXES.any(lower::endsWith) -> ContainerKind.COMPRESSED_TAR
            lower.endsWith(".tar") -> ContainerKind.TAR
            else -> throw IOException("unsupported archive format; choose ZIP, 7z, TAR, TAR.GZ, TAR.BZ2 or TAR.XZ")
        }
    }

    private fun expandCompressedTar(source: Path, target: Path, maxBytes: Long) {
        Files.newInputStream(source, StandardOpenOption.READ).use { raw ->
            BufferedInputStream(raw).use { buffered ->
                CompressorStreamFactory().createCompressorInputStream(buffered).use { compressed ->
                    Files.newOutputStream(target, StandardOpenOption.TRUNCATE_EXISTING).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var written = 0L
                        while (true) {
                            val read = compressed.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > maxBytes) throw IOException("expanded TAR exceeds the configured limit")
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    private fun readPrefix(path: Path, maxBytes: Int): ByteArray =
        Files.newInputStream(path, StandardOpenOption.READ).use { input ->
            val buffer = ByteArray(maxBytes)
            var used = 0
            while (used < buffer.size) {
                val read = input.read(buffer, used, buffer.size - used)
                if (read < 0) break
                used += read
            }
            buffer.copyOf(used)
        }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { index -> this[index] == prefix[index] }

    private fun ByteArray.hasTarMagic(): Boolean {
        if (size < TAR_MAGIC_OFFSET + TAR_MAGIC.size) return false
        return TAR_MAGIC.indices.all { index -> this[TAR_MAGIC_OFFSET + index] == TAR_MAGIC[index] }
    }

    private enum class ContainerKind { ZIP, SEVEN_Z, TAR, COMPRESSED_TAR }

    private const val SIGNATURE_BYTES = 512
    private const val TAR_MAGIC_OFFSET = 257
    private const val SEVEN_Z_MEMORY_LIMIT_KIB = 64 * 1024
    private const val DEFAULT_MAX_ARCHIVE_BYTES = 4L * 1024 * 1024 * 1024
    private const val DEFAULT_MAX_EXPANDED_TAR_BYTES = 8L * 1024 * 1024 * 1024
    private val ZIP_LOCAL = byteArrayOf(0x50, 0x4b, 0x03, 0x04)
    private val ZIP_EMPTY = byteArrayOf(0x50, 0x4b, 0x05, 0x06)
    private val SEVEN_Z = byteArrayOf(0x37, 0x7a, 0xbc.toByte(), 0xaf.toByte(), 0x27, 0x1c)
    private val GZIP = byteArrayOf(0x1f, 0x8b.toByte())
    private val XZ = byteArrayOf(0xfd.toByte(), 0x37, 0x7a, 0x58, 0x5a, 0x00)
    private val BZIP2 = byteArrayOf(0x42, 0x5a, 0x68)
    private val TAR_MAGIC = "ustar".toByteArray(Charsets.US_ASCII)
    private val COMPRESSED_TAR_SUFFIXES = listOf(".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz")
    private val ARCHIVE_SUFFIXES = COMPRESSED_TAR_SUFFIXES + listOf(".zip", ".7z", ".tar")
}

private class ZipGameArchive(private val archive: ZipFile) : GameArchive {
    private val nativeEntries: List<ZipEntry> = archive.entries().asSequence().toList()
    override val format = GameArchiveFormat.ZIP
    override val entries = nativeEntries.mapIndexed { index, entry ->
        GameArchiveEntry(
            ordinal = index,
            name = entry.name,
            kind = if (entry.isDirectory) ArchiveEntryKind.DIRECTORY else ArchiveEntryKind.FILE,
            size = entry.size.takeIf { it >= 0 },
        )
    }

    override fun open(entry: GameArchiveEntry): InputStream = archive.getInputStream(native(entry))
    override fun close() = archive.close()

    private fun native(entry: GameArchiveEntry): ZipEntry =
        nativeEntries.getOrNull(entry.ordinal) ?: throw IOException("archive entry is not part of this ZIP")
}

private class SevenZGameArchive(private val archive: SevenZFile) : GameArchive {
    private val nativeEntries: List<SevenZArchiveEntry> = archive.entries.toList()
    override val format = GameArchiveFormat.SEVEN_Z
    override val entries = nativeEntries.mapIndexed { index, entry ->
        GameArchiveEntry(
            ordinal = index,
            name = entry.name ?: "",
            kind = when {
                entry.isDirectory -> ArchiveEntryKind.DIRECTORY
                entry.isAntiItem -> ArchiveEntryKind.UNSUPPORTED
                else -> ArchiveEntryKind.FILE
            },
            size = entry.size.takeIf { it >= 0 },
        )
    }

    override fun open(entry: GameArchiveEntry): InputStream = archive.getInputStream(native(entry))
    override fun close() = archive.close()

    private fun native(entry: GameArchiveEntry): SevenZArchiveEntry =
        nativeEntries.getOrNull(entry.ordinal) ?: throw IOException("archive entry is not part of this 7z")
}

private class TarGameArchive(
    private val archive: TarFile,
    private val temporaryArchive: Path?,
) : GameArchive {
    private val nativeEntries: List<TarArchiveEntry> = archive.entries
    override val format = GameArchiveFormat.TAR
    override val entries = nativeEntries.mapIndexed { index, entry ->
        GameArchiveEntry(
            ordinal = index,
            name = entry.name,
            kind = when {
                entry.isDirectory -> ArchiveEntryKind.DIRECTORY
                entry.isFile -> ArchiveEntryKind.FILE
                else -> ArchiveEntryKind.UNSUPPORTED
            },
            size = entry.size.takeIf { it >= 0 },
        )
    }

    override fun open(entry: GameArchiveEntry): InputStream = archive.getInputStream(native(entry))

    override fun close() {
        try {
            archive.close()
        } finally {
            temporaryArchive?.let(Files::deleteIfExists)
        }
    }

    private fun native(entry: GameArchiveEntry): TarArchiveEntry =
        nativeEntries.getOrNull(entry.ordinal) ?: throw IOException("archive entry is not part of this TAR")
}
