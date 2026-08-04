package io.github.megajava505.androidport.archives

import io.github.megajava505.androidport.detection.ArchiveLimitException
import io.github.megajava505.androidport.detection.ArchiveLimits
import io.github.megajava505.androidport.detection.GameContentReader
import io.github.megajava505.androidport.detection.GameFile
import io.github.megajava505.androidport.detection.GameFileIndex
import io.github.megajava505.androidport.detection.IndexWarning
import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.PeAnalyzer
import io.github.megajava505.androidport.detection.SafeRelativePath
import java.util.Locale

object ArchiveGameIndexer {
    fun index(archive: GameArchive, limits: ArchiveLimits = ArchiveLimits()): GameFileIndex {
        val files = mutableListOf<GameFile>()
        val warnings = mutableListOf<IndexWarning>()
        val seenPaths = hashSetOf<String>()
        var declaredBytes = 0L
        var analyzedExecutables = 0

        archive.entries.forEachIndexed { index, entry ->
            if (index >= limits.maxEntries) {
                throw ArchiveLimitException("archive contains more than ${limits.maxEntries} entries")
            }
            if (entry.kind == ArchiveEntryKind.UNSUPPORTED) {
                warnings += IndexWarning("unsupported-archive-entry", entry.name)
                return@forEachIndexed
            }
            if (entry.kind == ArchiveEntryKind.DIRECTORY) return@forEachIndexed

            val normalized = when (val result = SafeRelativePath.normalize(entry.name)) {
                is PathResult.Valid -> result.path
                is PathResult.Invalid -> {
                    warnings += IndexWarning("unsafe-archive-path", "${entry.name}: ${result.reason}")
                    return@forEachIndexed
                }
            }
            val lowerPath = normalized.lowercase(Locale.ROOT)
            if (!seenPaths.add(lowerPath)) {
                warnings += IndexWarning("duplicate-archive-path", normalized)
                return@forEachIndexed
            }
            val depth = normalized.count { it == '/' } + 1
            if (depth > limits.maxPathDepth) {
                warnings += IndexWarning("archive-path-too-deep", normalized)
                return@forEachIndexed
            }
            entry.size?.let { size ->
                if (size < 0 || declaredBytes > limits.maxDeclaredUncompressedBytes - size) {
                    throw ArchiveLimitException("declared uncompressed size exceeds the configured limit")
                }
                declaredBytes += size
            }
            val peMetadata = if (
                normalized.endsWith(".exe", ignoreCase = true) &&
                analyzedExecutables < MAX_PE_FILES
            ) {
                analyzedExecutables += 1
                runCatching { archive.open(entry).use(PeAnalyzer::analyze) }
                    .getOrElse { error ->
                        warnings += IndexWarning(
                            "pe-analysis-failed",
                            "$normalized: ${error.message ?: error.javaClass.simpleName}",
                        )
                        null
                    }
            } else {
                null
            }
            files += GameFile(normalized, entry.size, peMetadata)
        }
        return GameFileIndex.fromFiles(files, warnings)
    }

    fun contentReader(archive: GameArchive): GameContentReader {
        val byPath = linkedMapOf<String, GameArchiveEntry>()
        archive.entries.asSequence()
            .filter { it.kind == ArchiveEntryKind.FILE }
            .forEach { entry ->
                val normalized = (SafeRelativePath.normalize(entry.name) as? PathResult.Valid)?.path
                    ?: return@forEach
                byPath.putIfAbsent(normalized.lowercase(Locale.ROOT), entry)
            }
        return GameContentReader { relativePath ->
            byPath[relativePath.lowercase(Locale.ROOT)]?.let(archive::open)
        }
    }

    private const val MAX_PE_FILES = 16
}
