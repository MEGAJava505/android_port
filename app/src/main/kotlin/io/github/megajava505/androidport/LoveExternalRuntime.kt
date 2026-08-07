package io.github.megajava505.androidport

import android.content.ClipData
import android.content.Context
import android.content.Intent
import io.github.megajava505.androidport.detection.EngineKind

internal object LoveExternalRuntime {
    private const val LOVE_PACKAGE = "org.love2d.android"
    private const val LOVE_MIME_TYPE = "*/*"

    fun intent(context: Context, game: ImportedGame): Intent? {
        if (!canOpen(game)) return null
        return Intent(Intent.ACTION_SEND).apply {
            type = LOVE_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, game.sourceUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri(game.sourceName, game.sourceUri)
            setPackage(LOVE_PACKAGE)
        }.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    private fun canOpen(game: ImportedGame): Boolean =
        game.detection.primary.engine == EngineKind.LOVE &&
            game.sourceKind != ImportSourceKind.DOCUMENT_TREE &&
            game.sourceName.endsWith(".love", ignoreCase = true)
}
