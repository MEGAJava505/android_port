package io.github.megajava505.androidport.runtimemkxp

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.stream.Collectors

internal data class MkxpRtpResolution(
    val paths: List<String>,
    val missingNames: List<String>,
)

/** Resolves only RTP directories carried inside the immutable imported payload. */
internal object MkxpRtpResolver {
    fun resolve(root: Path, declaredNames: List<String>): MkxpRtpResolution {
        if (declaredNames.isEmpty()) return MkxpRtpResolution(emptyList(), emptyList())
        val container = root.resolve(RTP_DIRECTORY).normalize()
        require(container.parent == root.normalize()) { "RTP container escaped the game root" }
        if (!Files.isDirectory(container)) return MkxpRtpResolution(emptyList(), declaredNames)

        val directories = Files.list(container).use { entries ->
            entries.filter { Files.isDirectory(it) }.map { it.fileName.toString() }.collect(Collectors.toList())
        }
        val byFoldedName = linkedMapOf<String, String>()
        directories.forEach { actualName ->
            val key = actualName.lowercase(Locale.ROOT)
            require(byFoldedName.putIfAbsent(key, actualName) == null) {
                "RTP directory names collide case-insensitively"
            }
        }

        val paths = mutableListOf<String>()
        val missing = mutableListOf<String>()
        declaredNames.forEach { declared ->
            val actual = byFoldedName[declared.lowercase(Locale.ROOT)]
            if (actual == null) missing += declared else paths += "$RTP_DIRECTORY/$actual"
        }
        return MkxpRtpResolution(paths.distinct(), missing)
    }

    fun mergeRuntimeOptions(options: Map<String, String>, resolution: MkxpRtpResolution): Map<String, String> {
        if (resolution.paths.isEmpty()) return options
        val explicit = options["RTP"]?.split(';')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
        return LinkedHashMap(options).apply {
            put("RTP", (explicit + resolution.paths).distinct().joinToString(";"))
        }
    }

    private const val RTP_DIRECTORY = "RTP"
}
