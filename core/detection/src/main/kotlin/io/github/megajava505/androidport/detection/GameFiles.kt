package io.github.megajava505.androidport.detection

import java.util.Locale

data class GameFile(
    val path: String,
    val size: Long? = null,
    val peMetadata: PeMetadata? = null,
)

data class IndexWarning(
    val code: String,
    val detail: String,
)

class GameFileIndex private constructor(
    val files: List<GameFile>,
    val warnings: List<IndexWarning>,
) {
    private val lowerPaths = files.associateBy { it.path.lowercase(Locale.ROOT) }

    fun hasExact(path: String): Boolean = lowerPaths.containsKey(path.lowercase(Locale.ROOT))

    fun hasFileName(name: String): Boolean {
        val lowerName = name.lowercase(Locale.ROOT)
        return files.any { it.path.substringAfterLast('/').lowercase(Locale.ROOT) == lowerName }
    }

    fun hasExtension(extension: String): Boolean {
        val suffix = if (extension.startsWith('.')) extension else ".$extension"
        return files.any { it.path.endsWith(suffix, ignoreCase = true) }
    }

    fun anyPath(predicate: (String) -> Boolean): Boolean = files.any { predicate(it.path) }

    fun firstPath(predicate: (String) -> Boolean): String? = files.firstOrNull { predicate(it.path) }?.path

    fun executableCandidateFiles(): List<GameFile> = files
        .asSequence()
        .filter { it.path.endsWith(".exe", ignoreCase = true) }
        .filterNot { file ->
            val name = file.path.substringAfterLast('/')
            name.startsWith("UnityCrashHandler", ignoreCase = true) ||
                name.contains("vcredist", ignoreCase = true) ||
                file.path.contains("/redist/", ignoreCase = true)
        }
        .sortedBy { it.path.count { character -> character == '/' } }
        .toList()

    fun executableCandidates(): List<String> = executableCandidateFiles().map(GameFile::path)

    companion object {
        fun fromPaths(paths: Iterable<String>): GameFileIndex = fromFiles(paths.map(::GameFile))

        fun fromFiles(input: Iterable<GameFile>, initialWarnings: List<IndexWarning> = emptyList()): GameFileIndex {
            val warnings = initialWarnings.toMutableList()
            val normalized = linkedMapOf<String, GameFile>()

            input.forEach { file ->
                when (val result = SafeRelativePath.normalize(file.path)) {
                    is PathResult.Valid -> normalized.putIfAbsent(
                        result.path.lowercase(Locale.ROOT),
                        file.copy(path = result.path),
                    )

                    is PathResult.Invalid -> warnings += IndexWarning(
                        code = "unsafe-path",
                        detail = "${file.path}: ${result.reason}",
                    )
                }
            }

            return GameFileIndex(normalized.values.toList(), warnings)
        }
    }
}

sealed interface PathResult {
    data class Valid(val path: String) : PathResult
    data class Invalid(val reason: String) : PathResult
}

object SafeRelativePath {
    private const val MAX_PATH_LENGTH = 4096
    private const val MAX_SEGMENT_LENGTH = 255
    private const val MAX_DEPTH = 64

    fun normalize(rawPath: String): PathResult {
        if (rawPath.isBlank()) return PathResult.Invalid("empty path")
        if ('\u0000' in rawPath) return PathResult.Invalid("NUL character")

        val slashPath = rawPath.replace('\\', '/')
        if (slashPath.startsWith('/')) return PathResult.Invalid("absolute path")
        if (slashPath.length > MAX_PATH_LENGTH) return PathResult.Invalid("path is too long")
        if (DRIVE_PREFIX.containsMatchIn(slashPath)) return PathResult.Invalid("drive-qualified path")

        val segments = slashPath.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty()) return PathResult.Invalid("empty path")
        if (segments.size > MAX_DEPTH) return PathResult.Invalid("path is too deep")
        if (segments.any { it == ".." }) return PathResult.Invalid("parent traversal")
        if (segments.any { it.length > MAX_SEGMENT_LENGTH }) return PathResult.Invalid("segment is too long")

        return PathResult.Valid(segments.joinToString("/"))
    }

    private val DRIVE_PREFIX = Regex("^[A-Za-z]:")
}
