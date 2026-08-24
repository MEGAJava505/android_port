package io.github.megajava505.androidport.runtimemkxp

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

/** Builds the small trusted JSON overlay consumed by the downstream mkxp-z config hook. */
internal object MkxpRuntimeConfig {
    private val booleanKeys = setOf(
        "fullscreen", "vsync", "frameSkip", "syncToRefreshrate", "enableHires",
        "integerScalingActive", "integerScalingLastMile", "enableReset", "enableSettings",
        "allowSymlinks", "pathCache", "fontKerning", "fontOutlineCrop",
    )
    private val integerKeys = setOf(
        "smoothScaling", "smoothScalingDown", "bitmapSmoothScaling", "bitmapSmoothScalingDown",
        "bicubicSharpness", "defScreenW", "defScreenH", "fixedFramerate", "maxTextureSize",
        "fontHinting", "fontHeightReporting",
    )
    private val numberKeys = setOf("textureScalingFactor", "framebufferScalingFactor", "atlasScalingFactor", "fontScale")
    private val stringKeys = setOf("windowTitle", "dataPathOrg", "dataPathApp", "execName")
    private val arrayKeys = setOf("RTP", "patches", "solidFonts", "fontSub", "rubyLoadpath", "preloadScript", "postloadScript")
    private val identifier = Regex("^[A-Za-z0-9._-]{1,128}$")

    fun write(root: Path, options: Map<String, String>): Path? {
        val engineOptions = options.filterKeys { it != "encoding" }
        if (engineOptions.isEmpty()) return null
        val values = linkedMapOf<String, String>()
        engineOptions.toSortedMap().forEach { (key, raw) ->
            values[key] = render(key, raw)
        }
        val output = root.resolve(".android-port-mkxp.json")
        val json = values.entries.joinToString(prefix = "{\n", postfix = "\n}\n", separator = ",\n") {
            "  ${quote(it.key)}: ${it.value}"
        }
        Files.write(
            output,
            json.toByteArray(StandardCharsets.UTF_8),
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
        return output
    }

    private fun render(key: String, raw: String): String = when {
        key in booleanKeys -> raw.toBooleanStrictOrNull()?.toString()
            ?: error("runtime option $key must be true or false")
        key in integerKeys -> raw.toIntOrNull()?.toString()
            ?: error("runtime option $key must be an integer")
        key in numberKeys -> raw.toDoubleOrNull()?.takeIf(Double::isFinite)?.toString()
            ?: error("runtime option $key must be a finite number")
        key in stringKeys -> {
            require(raw.isNotEmpty() && raw.length <= 4096 && raw.none { it == '\u0000' || it == '/' || it == '\\' }) {
                "runtime option $key must be a bounded scalar identifier"
            }
            if ((key == "dataPathOrg" || key == "dataPathApp" || key == "execName") && !identifier.matches(raw)) {
                error("runtime option $key must be a safe identifier")
            }
            quote(raw)
        }
        key in arrayKeys -> raw.split(';').filter(String::isNotBlank).joinToString(prefix = "[", postfix = "]") {
            val value = it.trim()
            require(
                value.length <= 4096 &&
                    !value.startsWith('/') &&
                    !value.startsWith('\\') &&
                    value.none { char -> char == '\u0000' || char == '\\' } &&
                    value.split('/').none { segment -> segment == ".." },
            ) {
                "runtime option $key contains an unsafe path"
            }
            quote(value)
        }
        else -> error("unsupported mkxp runtime option: $key")
    }

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    require(char >= ' ') { "runtime option contains a control character" }
                    append(char)
                }
            }
        }
        append('"')
    }
}
