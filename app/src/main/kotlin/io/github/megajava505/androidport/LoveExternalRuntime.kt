package io.github.megajava505.androidport

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.megajava505.androidport.detection.EngineKind

internal object LoveExternalRuntime {
    private const val LOVE_PACKAGE = "org.love2d.android"
    private const val LOVE_MIME_TYPE = "*/*"

    fun intent(context: Context, game: ImportedGame, contentUri: Uri = game.sourceUri): Intent? {
        if (!canOpen(game, contentUri)) return null
        return Intent(Intent.ACTION_SEND).apply {
            type = LOVE_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri(game.sourceName, contentUri)
            setPackage(LOVE_PACKAGE)
        }.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    fun isInstalled(context: Context): Boolean = Intent(Intent.ACTION_SEND).apply {
        type = LOVE_MIME_TYPE
        setPackage(LOVE_PACKAGE)
    }.resolveActivity(context.packageManager) != null

    fun directUri(game: ImportedGame): Uri? = game.sourceUri.takeIf {
        game.sourceKind != ImportSourceKind.DOCUMENT_TREE &&
            game.sourceName.endsWith(".love", ignoreCase = true)
    }

    private fun canOpen(game: ImportedGame, contentUri: Uri): Boolean =
        game.detection.primary.engine == EngineKind.LOVE &&
            contentUri.scheme in setOf("content", "file")
}
