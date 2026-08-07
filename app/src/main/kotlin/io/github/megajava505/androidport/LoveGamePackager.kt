package io.github.megajava505.androidport

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.storage.BoundedZipPackager
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal class LoveGamePackager(context: Context) {
    private val appContext = context.applicationContext
    private val root = appContext.filesDir.toPath().resolve(ROOT_DIRECTORY).toAbsolutePath().normalize()
    private val authority = "${appContext.packageName}.files"
    private val packager = BoundedZipPackager()

    fun ensureUri(game: ImportedGame, payload: Path?): Uri {
        require(game.detection.primary.engine == EngineKind.LOVE) { "the game is not a LÖVE project" }
        LoveExternalRuntime.directUri(game)?.let { return it }

        val sourcePayload = payload ?: throw IOException("prepare the game before packaging it for LÖVE")
        val versionId = FingerprintComputer.contentVersionId(game.fingerprint)
        val entryPoint = game.detection.primary.entryPoint ?: "main.lua"
        val prefix = entryPoint.substringBeforeLast('/', "")
        val target = root.resolve(game.id).resolve("$versionId.love").normalize()
        if (!target.startsWith(root) || target == root) throw IOException("invalid LÖVE package path")
        if (!Files.isRegularFile(target)) {
            packager.packageDirectory(
                source = sourcePayload,
                destination = target,
                requiredFiles = setOf("main.lua"),
                stripPrefix = prefix,
            )
        }
        return FileProvider.getUriForFile(appContext, authority, target.toFile())
    }

    private companion object {
        const val ROOT_DIRECTORY = "love-handoff"
    }
}
