package io.github.megajava505.androidport

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import io.github.megajava505.androidport.archives.ArchivePayloadExtractor
import io.github.megajava505.androidport.archives.GameArchiveContainer
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.storage.BoundedPayloadWriter
import io.github.megajava505.androidport.storage.ManagedPayloadInstaller
import io.github.megajava505.androidport.storage.PayloadCopyReport
import io.github.megajava505.androidport.storage.PreparedPayload
import java.io.File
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
                ImportSourceKind.ZIP_ARCHIVE,
                ImportSourceKind.SEVEN_Z_ARCHIVE,
                ImportSourceKind.TAR_ARCHIVE,
                -> copyArchive(game, destination)
                ImportSourceKind.SINGLE_FILE -> copySingleFile(game, destination)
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

    private fun copyArchive(game: ImportedGame, destination: Path): PayloadCopyReport {
        val tempDirectory = File(context.cacheDir, "prepare-archive").apply { mkdirs() }
        val tempFile = File.createTempFile("prepare-", ".archive", tempDirectory)
        try {
            context.contentResolver.openInputStream(game.sourceUri).use { source ->
                if (source == null) throw IOException("the source archive is no longer available")
                tempFile.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > MAX_ARCHIVE_BYTES) throw IOException("archive exceeds the preparation limit")
                        output.write(buffer, 0, read)
                    }
                }
            }
            return GameArchiveContainer.open(
                archivePath = tempFile.toPath(),
                temporaryDirectory = tempDirectory.toPath(),
                fileNameHint = game.sourceName,
                maxArchiveBytes = MAX_ARCHIVE_BYTES,
            ).use { archive -> ArchivePayloadExtractor.extract(archive, destination) }
        } finally {
            tempFile.delete()
        }
    }

    private fun copySingleFile(game: ImportedGame, destination: Path): PayloadCopyReport {
        val writer = BoundedPayloadWriter(destination)
        val document = DocumentFile.fromSingleUri(context, game.sourceUri)
        val declaredSize = document?.length()?.takeIf { it >= 0 }
        writer.addFile(game.sourceName, declaredSize) {
            context.contentResolver.openInputStream(game.sourceUri)
                ?: throw IOException("the source file is no longer available")
        }
        return writer.report()
    }

    private fun versionId(game: ImportedGame): String =
        game.fingerprint.values.takeIf { it.isNotEmpty() }?.let {
            FingerprintComputer.contentVersionId(game.fingerprint)
        } ?: throw IOException("the game must be rescanned before it can be prepared")

    private companion object {
        const val PAYLOAD_DIRECTORY = "game-payloads"
        const val MAX_ARCHIVE_BYTES = 4L * 1024 * 1024 * 1024
    }
}
