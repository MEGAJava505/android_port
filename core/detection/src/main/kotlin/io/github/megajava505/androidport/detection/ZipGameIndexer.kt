package io.github.megajava505.androidport.detection

import java.util.zip.ZipFile

data class ArchiveLimits(
    val maxEntries: Int = 25_000,
    val maxPathDepth: Int = 32,
    val maxDeclaredUncompressedBytes: Long = 32L * 1024 * 1024 * 1024,
)

class ArchiveLimitException(message: String) : IllegalArgumentException(message)

object ZipGameIndexer {
    fun index(zipFile: ZipFile, limits: ArchiveLimits = ArchiveLimits()): GameFileIndex {
        val files = mutableListOf<GameFile>()
        val warnings = mutableListOf<IndexWarning>()
        var declaredBytes = 0L
        var visitedEntries = 0
        var analyzedExecutables = 0

        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            visitedEntries += 1
            if (visitedEntries > limits.maxEntries) {
                throw ArchiveLimitException("archive contains more than ${limits.maxEntries} entries")
            }
            if (entry.isDirectory) continue

            val normalized = when (val result = SafeRelativePath.normalize(entry.name)) {
                is PathResult.Valid -> result.path
                is PathResult.Invalid -> {
                    warnings += IndexWarning("unsafe-archive-path", "${entry.name}: ${result.reason}")
                    continue
                }
            }

            val depth = normalized.count { it == '/' } + 1
            if (depth > limits.maxPathDepth) {
                warnings += IndexWarning("archive-path-too-deep", normalized)
                continue
            }

            val size = entry.size.takeIf { it >= 0 }
            if (size != null) {
                if (declaredBytes > limits.maxDeclaredUncompressedBytes - size) {
                    throw ArchiveLimitException("declared uncompressed size exceeds the configured limit")
                }
                declaredBytes += size
            }
            val peMetadata = if (
                normalized.endsWith(".exe", ignoreCase = true) &&
                analyzedExecutables < MAX_PE_FILES
            ) {
                analyzedExecutables += 1
                runCatching {
                    zipFile.getInputStream(entry).use(PeAnalyzer::analyze)
                }.getOrElse { error ->
                    warnings += IndexWarning(
                        "pe-analysis-failed",
                        "$normalized: ${error.message ?: error.javaClass.simpleName}",
                    )
                    null
                }
            } else {
                null
            }
            files += GameFile(normalized, size, peMetadata)
        }

        return GameFileIndex.fromFiles(files, warnings)
    }

    private const val MAX_PE_FILES = 16
}
