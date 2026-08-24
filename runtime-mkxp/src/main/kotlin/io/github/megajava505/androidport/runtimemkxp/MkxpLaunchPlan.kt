package io.github.megajava505.androidport.runtimemkxp

import io.github.megajava505.androidport.detection.EngineKind
import java.nio.charset.Charset
import java.util.Locale

internal enum class RgssGeneration(val engine: EngineKind, val libraryPrefix: String) {
    RGSS1(EngineKind.RPG_MAKER_XP, "rgss1"),
    RGSS2(EngineKind.RPG_MAKER_VX, "rgss2"),
    RGSS3(EngineKind.RPG_MAKER_VX_ACE, "rgss3"),
}

internal data class MkxpLaunchPlan(
    val generation: RgssGeneration,
    val scriptsArchive: String,
    val title: String?,
    val rtpNames: List<String>,
    val encoding: String,
    val launchArguments: List<String>,
)

internal object MkxpLaunchPlanParser {
    private const val MAX_INI_BYTES = 64 * 1024
    private val safeArchive = Regex("^[A-Za-z0-9 _./-]+\\.(?:rxdata|rvdata|rvdata2)$", RegexOption.IGNORE_CASE)
    private val safeRtpName = Regex("^[\\p{L}\\p{N} _.-]{1,128}$")
    private val supportedEncodings = setOf("UTF-8", "WINDOWS-1252", "SHIFT_JIS")

    fun parse(
        bytes: ByteArray,
        expectedEngine: EngineKind?,
        runtimeOptions: Map<String, String>,
        launchArguments: List<String>,
    ): MkxpLaunchPlan {
        require(bytes.size <= MAX_INI_BYTES) { "Game.ini exceeds the metadata limit" }
        val values = parseIni(bytes.toString(Charset.forName("windows-1252")))
        val library = values["library"]?.substringAfterLast('\\')?.substringAfterLast('/')?.lowercase()
            ?: error("Game.ini does not declare Library")
        val generation = RgssGeneration.entries.singleOrNull { library.startsWith(it.libraryPrefix) }
            ?: error("unsupported RGSS library: $library")
        require(expectedEngine == null || generation.engine == expectedEngine) { "detected engine does not match Game.ini" }
        val scripts = values["scripts"]?.replace('\\', '/') ?: defaultScripts(generation)
        require(safeArchive.matches(scripts) && ".." !in scripts.split('/')) { "unsafe scripts archive path" }
        val encoding = runtimeOptions["encoding"]?.uppercase() ?: defaultEncoding(generation)
        require(encoding in supportedEncodings) { "unsupported text encoding" }
        val rtpNames = listOf("rtp", "rtp1", "rtp2", "rtp3")
            .flatMap { key -> values[key].orEmpty().split(';', ',') }
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy { it.lowercase(Locale.ROOT) }
        require(rtpNames.size <= MAX_RTP_NAMES && rtpNames.all(safeRtpName::matches)) {
            "Game.ini contains an invalid RTP declaration"
        }
        return MkxpLaunchPlan(
            generation = generation,
            scriptsArchive = scripts,
            title = values["title"]?.takeIf(String::isNotBlank),
            rtpNames = rtpNames,
            encoding = encoding,
            launchArguments = launchArguments.toList(),
        )
    }

    private fun parseIni(text: String): Map<String, String> = buildMap {
        var inGame = false
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith('[') && line.endsWith(']')) {
                inGame = line.equals("[Game]", ignoreCase = true)
            } else if (inGame && !line.startsWith(';') && !line.startsWith('#')) {
                val separator = line.indexOf('=')
                if (separator > 0) put(line.substring(0, separator).trim().lowercase(), line.substring(separator + 1).trim())
            }
        }
    }

    private fun defaultScripts(generation: RgssGeneration): String = when (generation) {
        RgssGeneration.RGSS1 -> "Data/Scripts.rxdata"
        RgssGeneration.RGSS2 -> "Data/Scripts.rvdata"
        RgssGeneration.RGSS3 -> "Data/Scripts.rvdata2"
    }

    private fun defaultEncoding(generation: RgssGeneration): String =
        if (generation == RgssGeneration.RGSS1) "WINDOWS-1252" else "UTF-8"

    private const val MAX_RTP_NAMES = 16
}
