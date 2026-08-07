package io.github.megajava505.androidport.detection

import java.io.ByteArrayOutputStream
import java.io.IOException

data class RpgMakerRuntimeAssessment(
    val engine: EngineKind,
    val metadataPath: String?,
    val rgssLibrary: String?,
    val rtpDeclared: Boolean?,
    val warnings: List<IndexWarning>,
) {
    val rgssVersion: Int? = rgssLibrary
        ?.substringAfter("rgss", "")
        ?.substringBefore(".")
        ?.toIntOrNull()

    fun runtimeCandidate(): RuntimeCandidate = when (engine) {
        EngineKind.RPG_MAKER_2000_2003 -> RuntimeCandidate(
            runtimeId = "easyrpg",
            score = 100,
            reason = if (rtpDeclared == false) {
                "EasyRPG module; RTP assets are not declared and must remain user-supplied"
            } else {
                "EasyRPG module; user-supplied RTP may be required"
            },
        )

        EngineKind.RPG_MAKER_XP,
        EngineKind.RPG_MAKER_VX,
        EngineKind.RPG_MAKER_VX_ACE,
        -> RuntimeCandidate(
            runtimeId = "mkxp-rgss",
            score = 100,
            reason = rgssLibrary?.let { library ->
                "MKXP RGSS channel for $library" + if (rtpDeclared == false) {
                    "; RTP assets are not declared and may be required"
                } else {
                    ""
                }
            } ?: "MKXP RGSS channel; RGSS library version was not proven",
        )

        else -> error("unsupported RPG Maker engine $engine")
    }

    fun evidence(): DetectionEvidence? {
        val path = metadataPath ?: return null
        val detail = buildString {
            rgssLibrary?.let { append("library ").append(it) }
            rtpDeclared?.let {
                if (isNotEmpty()) append("; ")
                append(if (it) "RTP declared" else "RTP not declared")
            }
        }.ifBlank { "RPG Maker runtime metadata" }
        return DetectionEvidence(path, detail)
    }
}

/** Parses only bounded RPG Maker runtime metadata; it never executes an INI or plugin. */
object RpgMakerRuntimeProbe {
    fun assess(
        index: GameFileIndex,
        engine: EngineKind,
        reader: GameContentReader,
        maxMetadataBytes: Int = DEFAULT_MAX_METADATA_BYTES,
    ): RpgMakerRuntimeAssessment {
        require(engine in RPG_MAKER_ENGINES)
        require(maxMetadataBytes > 0)
        val metadata = index.files.firstOrNull { file ->
            file.path.equals("Game.ini", ignoreCase = true) ||
                file.path.endsWith("/Game.ini", ignoreCase = true)
        } ?: return RpgMakerRuntimeAssessment(engine, null, null, null, emptyList())
        if (metadata.size != null && metadata.size > maxMetadataBytes) {
            return unreadable(engine, metadata.path, "metadata exceeds the configured size limit")
        }
        val input = try {
            reader.open(metadata.path)
        } catch (error: IOException) {
            return unreadable(engine, metadata.path, error.message ?: "metadata cannot be opened")
        } catch (error: RuntimeException) {
            return unreadable(engine, metadata.path, error.message ?: "metadata cannot be opened")
        } ?: return unreadable(engine, metadata.path, "metadata cannot be opened")
        val text = input.use { readBounded(it, maxMetadataBytes) }
            ?: return unreadable(engine, metadata.path, "metadata exceeds the configured size limit")
        val values = parseKeyValues(text)
        val library = values["library"]
            ?.substringAfterLast('\\')
            ?.substringAfterLast('/')
            ?.lowercase()
        val rtp = values["rtp"]?.trim()?.isNotEmpty()
        return RpgMakerRuntimeAssessment(engine, metadata.path, library, rtp, emptyList())
    }

    private fun parseKeyValues(text: String): Map<String, String> = buildMap {
        text.lineSequence().forEach { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) return@forEach
            val key = line.substring(0, separator).trim().lowercase()
            if (key !in setOf("library", "rtp")) return@forEach
            put(key, line.substring(separator + 1).trim())
        }
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): String? {
        val output = ByteArrayOutputStream(minOf(limit, DEFAULT_BUFFER_SIZE))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total = try {
                Math.addExact(total, read)
            } catch (_: ArithmeticException) {
                return null
            }
            if (total > limit) return null
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun unreadable(engine: EngineKind, path: String, detail: String) =
        RpgMakerRuntimeAssessment(
            engine = engine,
            metadataPath = path,
            rgssLibrary = null,
            rtpDeclared = null,
            warnings = listOf(IndexWarning("rpgmaker-runtime-unreadable", path + ": " + detail)),
        )

    private val RPG_MAKER_ENGINES = setOf(
        EngineKind.RPG_MAKER_2000_2003,
        EngineKind.RPG_MAKER_XP,
        EngineKind.RPG_MAKER_VX,
        EngineKind.RPG_MAKER_VX_ACE,
    )
    private const val DEFAULT_MAX_METADATA_BYTES = 64 * 1024
}
