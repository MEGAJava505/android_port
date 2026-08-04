package io.github.megajava505.androidport

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import io.github.megajava505.androidport.storage.BoundedPayloadWriter
import io.github.megajava505.androidport.storage.ManagedPayloadInstaller
import io.github.megajava505.androidport.storage.PayloadCopyReport
import io.github.megajava505.androidport.storage.PreparedPayload
import io.github.megajava505.androidport.storage.ZipPayloadExtractor
import java.io.IOException
import java.nio.file.Path
import java.util.ArrayDeque

class ManagedGameStore(private val context: Context) {
    private val installer = ManagedPayloadInstaller(context.filesDir.toPath().resolve(PAYLOAD_DIRECTORY))

    fun prepare(game: ImportedGame): PreparedPayload {
        val versionId = versionId(game)
        return installer.prepare(game.id, versionId) { destination ->
            when (game.sourceKind) {
                ImportSourceKind.DOCUMENT_TREE -> copyTree(game, destination)
                ImportSourceKind.ZIP_ARCHIVE -> copyZip(game, destination)
            }
        }
    }

    fun find(game: ImportedGame): Path? = runCatching {
        installer.find(game.id, versionId(game))
    }.getOrNull()

    private fun copyTree(game: ImportedGame, destination: Path): PayloadCopyReport {
        val root = DocumentFile.fromTreeUri(context, game.sourceUri)
            ?: throw IOException("the source folder is no longer available")
        data class Pending(val document: DocumentFile, val relativePath: String)

        val writer = BoundedPayloadWriter(destination)
        val pending = ArrayDeque<Pending>()
        pending += Pending(root, "")
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            val children = try {
                current.document.listFiles()
            } catch (error: RuntimeException) {
                throw IOException("the document provider failed at ${current.relativePath}", error)
            }
            children.forEach { child ->
                val name = child.name ?: throw IOException("the document provider returned an unnamed entry")
                val relative = listOf(current.relativePath, name).filter(String::isNotEmpty).joinToString("/")
                if (child.isDirectory) {
                    writer.addDirectory(relative)
                    pending += Pending(child, relative)
                } else if (child.isFile) {
                    writer.addFile(relative, child.length().takeIf { it > 0 }) {
                        context.contentResolver.openInputStream(child.uri)
                            ?: throw IOException("cannot open $relative")
                    }
                }
            }
        }
        return writer.report()
    }

    private fun copyZip(game: ImportedGame, destination: Path): PayloadCopyReport {
        val input = context.contentResolver.openInputStream(game.sourceUri)
            ?: throw IOException("the source ZIP is no longer available")
        return input.use { ZipPayloadExtractor.extract(it, destination) }
    }

    private fun versionId(game: ImportedGame): String =
        game.fingerprint.values[STRUCTURE_FINGERPRINT]
            ?: throw IOException("the game must be rescanned before it can be prepared")

    private companion object {
        const val PAYLOAD_DIRECTORY = "game-payloads"
        const val STRUCTURE_FINGERPRINT = "structure.v1"
    }
}
