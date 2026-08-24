package io.github.megajava505.androidport.runtimemkxp

import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Installs only APK-owned, audited compatibility code selected by a known module ID. */
internal object MkxpCompatibilityModuleInstaller {
    const val OPTION_KEY = "androidPortCompatibilityModules"

    private data class Script(val asset: String, val outputName: String)
    private data class Definition(
        val preload: List<Script>,
        val postload: List<Script>,
    )

    private val definitions = mapOf(
        "lona-rpg-0.8.8" to Definition(
            preload = listOf(
                Script("android-port-compatibility/lona-policy.rb", "00-lona-policy.rb"),
                Script("win32_wrap.rb", "win32_wrap.rb"),
                Script("android-port-compatibility/lona-win32.rb", "10-lona-win32.rb"),
                Script("kgl2_wrap.rb", "kgl2_wrap.rb"),
            ),
            postload = listOf(
                Script("android-port-compatibility/lona-postload.rb", "90-lona-postload.rb"),
            ),
        ),
    )

    fun install(
        root: Path,
        options: Map<String, String>,
        openAsset: (String) -> InputStream,
    ): Map<String, String> {
        val rawModules = options[OPTION_KEY] ?: return options
        val moduleIds = rawModules.split(';').map(String::trim)
        require(moduleIds.isNotEmpty() && moduleIds.all(MODULE_ID::matches)) {
            "$OPTION_KEY contains an invalid module ID"
        }
        require(moduleIds.distinct().size == moduleIds.size) {
            "$OPTION_KEY contains a duplicate module ID"
        }
        val selected = moduleIds.map { id ->
            definitions[id] ?: throw IllegalArgumentException("unsupported MKXP compatibility module: $id")
        }

        val directory = root.resolve(OUTPUT_DIRECTORY).normalize()
        require(directory.parent == root.normalize()) { "compatibility output escaped the game root" }
        if (Files.exists(directory)) {
            throw IOException("game payload uses the reserved compatibility path")
        }
        Files.createDirectory(directory)

        val installed = linkedMapOf<String, String>()
        (selected.flatMap(Definition::preload) + selected.flatMap(Definition::postload)).forEach { script ->
            val previous = installed.putIfAbsent(script.outputName, script.asset)
            require(previous == null || previous == script.asset) {
                "compatibility modules collide at ${script.outputName}"
            }
        }
        installed.forEach { (outputName, asset) ->
            val output = directory.resolve(outputName).normalize()
            require(output.parent == directory) { "unsafe compatibility script name" }
            openAsset(asset).use { input ->
                Files.newOutputStream(output, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use(input::copyTo)
            }
        }

        val engineOptions = LinkedHashMap(options)
        engineOptions.remove(OPTION_KEY)
        val modulePreloads = selected.flatMap(Definition::preload).map { "$OUTPUT_DIRECTORY/${it.outputName}" }
        val modulePostloads = selected.flatMap(Definition::postload).map { "$OUTPUT_DIRECTORY/${it.outputName}" }
        engineOptions["preloadScript"] = joinPaths(modulePreloads + parsePaths(engineOptions["preloadScript"]))
        engineOptions["postloadScript"] = joinPaths(parsePaths(engineOptions["postloadScript"]) + modulePostloads)
        return engineOptions
    }

    private fun parsePaths(raw: String?): List<String> =
        raw?.split(';')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()

    private fun joinPaths(paths: List<String>): String = paths.distinct().joinToString(";")

    private const val OUTPUT_DIRECTORY = ".android-port-runtime"
    private val MODULE_ID = Regex("^[a-z0-9]+(?:[.-][a-z0-9]+)*$")
}
