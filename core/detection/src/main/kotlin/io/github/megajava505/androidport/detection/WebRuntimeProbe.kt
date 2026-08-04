package io.github.megajava505.androidport.detection

import java.io.InputStream
import java.util.Locale

enum class WebRuntimeDecision {
    COMPATIBLE,
    WINDOWS_FALLBACK,
    NOT_APPLICABLE,
}

data class WebCompatibilityIssue(
    val code: String,
    val path: String,
    val detail: String,
)

data class WebRuntimeAssessment(
    val decision: WebRuntimeDecision,
    val issues: List<WebCompatibilityIssue>,
    val inspectedFiles: Int,
)

object WebRuntimeProbe {
    private val webEngines = setOf(EngineKind.HTML5, EngineKind.RPG_MAKER_MV, EngineKind.RPG_MAKER_MZ)
    private val enabledPlugin = Regex(
        """\{\s*[\"']name[\"']\s*:\s*[\"']([^\"']+)[\"']\s*,\s*[\"']status[\"']\s*:\s*true""",
        RegexOption.IGNORE_CASE,
    )
    private val nodeMarkers = listOf(
        Regex("""\brequire\s*\(\s*[\"'](?:fs|child_process|nw\.gui|electron|process)[\"']""", RegexOption.IGNORE_CASE),
        Regex("""\bnw\.(?:Window|Shell|App|Clipboard)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bprocess\.(?:versions|platform|cwd|env)\b""", RegexOption.IGNORE_CASE),
    )

    fun assess(
        index: GameFileIndex,
        engine: EngineKind,
        entryPoint: String?,
        reader: GameContentReader,
    ): WebRuntimeAssessment {
        if (engine !in webEngines) {
            return WebRuntimeAssessment(WebRuntimeDecision.NOT_APPLICABLE, emptyList(), 0)
        }
        if (entryPoint == null) {
            return WebRuntimeAssessment(
                WebRuntimeDecision.WINDOWS_FALLBACK,
                listOf(WebCompatibilityIssue("missing-entry-point", "", "no HTML entry point was detected")),
                0,
            )
        }

        val issues = mutableListOf<WebCompatibilityIssue>()
        val root = entryPoint.substringBeforeLast('/', "")
        val filesInRoot = index.files.filter { file -> root.isEmpty() || file.path.startsWith("$root/", true) }
        filesInRoot.firstOrNull { it.path.endsWith(".node", true) }?.let { file ->
            issues += WebCompatibilityIssue(
                "native-node-module",
                file.path,
                "Android WebView cannot load a Windows native Node module",
            )
        }
        filesInRoot.firstOrNull { it.path.endsWith("app.asar", true) }?.let { file ->
            issues += WebCompatibilityIssue(
                "electron-package",
                file.path,
                "Electron packages require a desktop runtime",
            )
        }

        var inspected = 0
        val packagePath = child(root, "package.json")
        index.findExact(packagePath)?.let { file ->
            readText(reader, file.path, MAX_METADATA_BYTES)?.let { content ->
                inspected += 1
                if (Regex("""[\"']node-main[\"']\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(content)) {
                    issues += WebCompatibilityIssue(
                        "nwjs-node-main",
                        file.path,
                        "the package declares a Node entry point",
                    )
                }
            }
        }

        if (engine == EngineKind.RPG_MAKER_MV || engine == EngineKind.RPG_MAKER_MZ) {
            val pluginListPath = child(root, "js/plugins.js")
            index.findExact(pluginListPath)?.let { pluginList ->
                readText(reader, pluginList.path, MAX_PLUGIN_LIST_BYTES)?.let { content ->
                    inspected += 1
                    enabledPlugin.findAll(content)
                        .map { match -> match.groupValues[1] }
                        .filter(::safePluginName)
                        .distinctBy { it.lowercase(Locale.ROOT) }
                        .take(MAX_PLUGINS)
                        .forEach { pluginName ->
                            val pluginPath = child(root, "js/plugins/$pluginName.js")
                            val plugin = index.findExact(pluginPath) ?: return@forEach
                            val source = readText(reader, plugin.path, MAX_PLUGIN_BYTES) ?: return@forEach
                            inspected += 1
                            if (nodeMarkers.any { marker -> marker.containsMatchIn(source) }) {
                                issues += WebCompatibilityIssue(
                                    "enabled-plugin-needs-node",
                                    plugin.path,
                                    "an enabled RPG Maker plugin uses a desktop Node/NW.js API",
                                )
                            }
                        }
                }
            }
        }

        return WebRuntimeAssessment(
            decision = if (issues.isEmpty()) WebRuntimeDecision.COMPATIBLE else WebRuntimeDecision.WINDOWS_FALLBACK,
            issues = issues,
            inspectedFiles = inspected,
        )
    }

    private fun GameFileIndex.findExact(path: String): GameFile? =
        files.firstOrNull { it.path.equals(path, ignoreCase = true) }

    private fun child(root: String, path: String): String = if (root.isEmpty()) path else "$root/$path"

    private fun safePluginName(name: String): Boolean =
        name.isNotBlank() && name.length <= 128 && name.none { it == '/' || it == '\\' || it == '\u0000' }

    private fun readText(reader: GameContentReader, path: String, maxBytes: Int): String? {
        val input = runCatching { reader.open(path) }.getOrNull() ?: return null
        return input.use { readBounded(it, maxBytes) }?.toString(Charsets.UTF_8)
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val content = input.readNBytes(maxBytes + 1)
        return content.takeIf { it.size <= maxBytes }
    }

    private const val MAX_METADATA_BYTES = 512 * 1024
    private const val MAX_PLUGIN_LIST_BYTES = 1024 * 1024
    private const val MAX_PLUGIN_BYTES = 2 * 1024 * 1024
    private const val MAX_PLUGINS = 128
}
