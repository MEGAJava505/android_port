package io.github.megajava505.androidport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import io.github.megajava505.androidport.detection.ArchiveLimits
import io.github.megajava505.androidport.detection.DetectorPipeline
import io.github.megajava505.androidport.detection.DetectionResult
import io.github.megajava505.androidport.detection.GameFile
import io.github.megajava505.androidport.detection.GameFileIndex
import io.github.megajava505.androidport.detection.IndexWarning
import io.github.megajava505.androidport.detection.ZipGameIndexer
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.UUID
import java.util.zip.ZipFile

data class ImportedGame(
    val id: String,
    val title: String,
    val sourceUri: Uri,
    val indexedFiles: Int,
    val detection: DetectionResult,
)

class AndroidGameIndexer(
    private val context: Context,
    private val detector: DetectorPipeline = DetectorPipeline.default(),
) {
    fun indexTree(uri: Uri): ImportedGame {
        val root = DocumentFile.fromTreeUri(context, uri)
            ?: throw IOException("the selected provider did not expose a document tree")
        val index = walkTree(root)
        return imported(uri, root.name ?: displayName(uri), index)
    }

    fun indexZip(uri: Uri): ImportedGame {
        val title = displayName(uri)
        val tempDirectory = File(context.cacheDir, "import-scan").apply { mkdirs() }
        val tempFile = File.createTempFile("scan-", ".zip", tempDirectory)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                if (input == null) throw IOException("the selected document cannot be opened")
                tempFile.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > MAX_ARCHIVE_BYTES) {
                            throw IOException("archive exceeds the ${MAX_ARCHIVE_BYTES / GIB} GiB scan limit")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }

            val index = ZipFile(tempFile).use { ZipGameIndexer.index(it, ArchiveLimits()) }
            return imported(uri, title.removeSuffix(".zip"), index)
        } finally {
            tempFile.delete()
        }
    }

    fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val value = cursor.getString(0)
                if (!value.isNullOrBlank()) return value
            }
        }
        return uri.lastPathSegment?.substringAfterLast(':') ?: "Imported game"
    }

    private fun imported(uri: Uri, title: String, index: GameFileIndex) = ImportedGame(
        id = UUID.randomUUID().toString(),
        title = title,
        sourceUri = uri,
        indexedFiles = index.files.size,
        detection = detector.detect(index),
    )

    private fun walkTree(root: DocumentFile): GameFileIndex {
        data class Pending(val document: DocumentFile, val relativePath: String, val depth: Int)

        val pending = ArrayDeque<Pending>()
        val files = mutableListOf<GameFile>()
        val warnings = mutableListOf<IndexWarning>()
        var visited = 0
        pending += Pending(root, "", 0)

        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            val children = try {
                current.document.listFiles()
            } catch (error: RuntimeException) {
                warnings += IndexWarning("provider-error", error.message ?: current.relativePath)
                continue
            }

            children.forEach { child ->
                visited += 1
                if (visited > MAX_TREE_ENTRIES) {
                    throw IOException("folder contains more than $MAX_TREE_ENTRIES entries")
                }
                val name = child.name ?: return@forEach
                val relative = listOf(current.relativePath, name).filter(String::isNotEmpty).joinToString("/")
                if (child.isDirectory) {
                    if (current.depth + 1 > MAX_TREE_DEPTH) {
                        warnings += IndexWarning("tree-too-deep", relative)
                    } else {
                        pending += Pending(child, relative, current.depth + 1)
                    }
                } else if (child.isFile) {
                    files += GameFile(relative, child.length().takeIf { it >= 0 })
                }
            }
        }

        return GameFileIndex.fromFiles(files, warnings)
    }

    private companion object {
        const val MAX_TREE_ENTRIES = 25_000
        const val MAX_TREE_DEPTH = 32
        const val GIB = 1024L * 1024 * 1024
        const val MAX_ARCHIVE_BYTES = 4L * GIB
    }
}
