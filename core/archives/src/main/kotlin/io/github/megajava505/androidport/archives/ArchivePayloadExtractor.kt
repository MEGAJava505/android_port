package io.github.megajava505.androidport.archives

import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import io.github.megajava505.androidport.storage.BoundedPayloadWriter
import io.github.megajava505.androidport.storage.PayloadCopyLimits
import io.github.megajava505.androidport.storage.PayloadCopyException
import io.github.megajava505.androidport.storage.PayloadCopyReport
import java.nio.file.Path
import java.util.Locale

object ArchivePayloadExtractor {
    fun extract(
        archive: GameArchive,
        destination: Path,
        limits: PayloadCopyLimits = PayloadCopyLimits(),
    ): PayloadCopyReport {
        val writer = BoundedPayloadWriter(destination, limits)
        val seenPaths = hashSetOf<String>()
        archive.entries.forEachIndexed { index, entry ->
            if (index >= limits.maxEntries) {
                throw PayloadCopyException("archive contains more than ${limits.maxEntries} entries")
            }
            if (entry.kind == ArchiveEntryKind.UNSUPPORTED) return@forEachIndexed
            val normalized = (SafeRelativePath.normalize(entry.name) as? PathResult.Valid)?.path
                ?: return@forEachIndexed
            if (!seenPaths.add(normalized.lowercase(Locale.ROOT))) return@forEachIndexed
            when (entry.kind) {
                ArchiveEntryKind.DIRECTORY -> writer.addDirectory(normalized)
                ArchiveEntryKind.FILE -> writer.addFile(normalized, entry.size) { archive.open(entry) }
                ArchiveEntryKind.UNSUPPORTED -> Unit
            }
        }
        return writer.report()
    }
}
