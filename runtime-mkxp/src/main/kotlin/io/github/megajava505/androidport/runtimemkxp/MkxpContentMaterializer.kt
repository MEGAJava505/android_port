package io.github.megajava505.androidport.runtimemkxp

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.github.megajava505.androidport.runtimeipc.RuntimeGameContentContract
import java.io.InputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal data class MaterializedMkxpContent(
    val root: Path,
    val plan: MkxpLaunchPlan,
    val rtpResolution: MkxpRtpResolution,
)

internal class MkxpContentMaterializer(
    private val resolver: ContentResolver,
    private val openRuntimeAsset: (String) -> InputStream,
    private val maxFiles: Int = 100_000,
    private val maxBytes: Long = 8L * 1024 * 1024 * 1024,
) {
    fun materialize(
        rootUri: Uri,
        destination: Path,
        expectedEngine: io.github.megajava505.androidport.detection.EngineKind?,
        runtimeOptions: Map<String, String>,
        launchArguments: List<String>,
        disabledPaths: Set<String>,
    ): MaterializedMkxpContent {
        require(rootUri.scheme == ContentResolver.SCHEME_CONTENT && rootUri.query == null && rootUri.fragment == null)
        if (Files.exists(destination)) destination.toFile().deleteRecursively()
        Files.createDirectories(destination)
        val budget = Budget()
        copyDirectory(rootUri, destination, "", disabledPaths.map(::normalize).toSet(), budget)
        val gameIni = destination.resolve("Game.ini")
        if (!Files.isRegularFile(gameIni)) throw IOException("Game.ini is unavailable")
        val preparedOptions = MkxpCompatibilityModuleInstaller.install(
            destination,
            runtimeOptions,
            openRuntimeAsset,
        )
        val plan = MkxpLaunchPlanParser.parse(Files.readAllBytes(gameIni), expectedEngine, preparedOptions, launchArguments)
        if (!Files.isRegularFile(destination.resolve(plan.scriptsArchive).normalize())) {
            throw IOException("RGSS scripts archive is unavailable: ${plan.scriptsArchive}")
        }
        val rtpResolution = MkxpRtpResolver.resolve(destination, plan.rtpNames)
        MkxpRuntimeConfig.write(destination, MkxpRtpResolver.mergeRuntimeOptions(preparedOptions, rtpResolution))
        return MaterializedMkxpContent(destination, plan, rtpResolution)
    }

    private fun copyDirectory(uri: Uri, output: Path, relative: String, disabled: Set<String>, budget: Budget) {
        var offset = 0
        do {
            val pageUri = RuntimeGameContentContract.childrenUri(uri, offset)
            val cursor = resolver.query(
                pageUri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, RuntimeGameContentContract.COLUMN_MIME_TYPE),
                null,
                null,
                null,
            ) ?: throw IOException("content provider did not return directory entries")
            var count = 0
            var hasMore = false
            cursor.use {
                val nameColumn = it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = it.getColumnIndexOrThrow(OpenableColumns.SIZE)
                val typeColumn = it.getColumnIndexOrThrow(RuntimeGameContentContract.COLUMN_MIME_TYPE)
                while (it.moveToNext()) {
                    count++
                    val name = it.getString(nameColumn)
                    require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name)
                    val childRelative = if (relative.isEmpty()) name else "$relative/$name"
                    if (childRelative in disabled || disabled.any { path -> childRelative.startsWith("$path/") }) continue
                    val childUri = uri.buildUpon().appendPath(name).build()
                    val target = output.resolve(name).normalize()
                    require(target.parent == output.normalize()) { "unsafe content child" }
                    val mime = it.getString(typeColumn)
                    if (mime == RuntimeGameContentContract.DIRECTORY_MIME_TYPE) {
                        Files.createDirectory(target)
                        copyDirectory(childUri, target, childRelative, disabled, budget)
                    } else {
                        val declaredSize = if (it.isNull(sizeColumn)) null else it.getLong(sizeColumn)
                        copyFile(childUri, target, declaredSize, budget)
                    }
                }
                hasMore = it.extras.getBoolean(RuntimeGameContentContract.EXTRA_HAS_MORE, false)
            }
            offset = Math.addExact(offset, count)
            if (hasMore && count == 0) throw IOException("content provider returned an empty non-terminal page")
        } while (hasMore)
    }

    private fun copyFile(uri: Uri, target: Path, declaredSize: Long?, budget: Budget) {
        budget.files++
        if (budget.files > maxFiles) throw IOException("game payload exceeds the file limit")
        if (declaredSize != null && (declaredSize < 0 || declaredSize > maxBytes - budget.bytes)) {
            throw IOException("game payload exceeds the byte limit")
        }
        resolver.openInputStream(uri)?.use { input ->
            Files.newOutputStream(target).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    budget.bytes = Math.addExact(budget.bytes, read.toLong())
                    if (budget.bytes > maxBytes) throw IOException("game payload exceeds the byte limit")
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IOException("game content file is unavailable")
    }

    private fun normalize(path: String): String = path.replace('\\', '/').trim('/')
    private class Budget(var files: Int = 0, var bytes: Long = 0)
}
