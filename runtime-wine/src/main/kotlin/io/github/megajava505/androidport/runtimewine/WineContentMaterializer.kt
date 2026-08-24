package io.github.megajava505.androidport.runtimewine

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.github.megajava505.androidport.runtimeipc.RuntimeGameContentContract
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Comparator
import java.util.Locale
import java.util.UUID

internal data class WineContentEntry(
    val name: String,
    val declaredBytes: Long?,
    val directory: Boolean,
)

internal data class WineContentPage(
    val entries: List<WineContentEntry>,
    val hasMore: Boolean,
)

internal interface WineContentSource {
    fun list(relativeDirectory: String, offset: Int): WineContentPage
    fun open(relativeFile: String): InputStream
}

internal data class MaterializedWineContent(
    val root: Path,
    val files: Int,
    val directories: Int,
    val bytes: Long,
    val skippedEntries: Int,
)

/** Atomically materializes a bounded read-only content tree for Wine. */
internal class WineContentMaterializer(
    private val maxEntries: Int = 200_000,
    private val maxFileBytes: Long = 16L * 1024L * 1024L * 1024L,
    private val maxTotalBytes: Long = 32L * 1024L * 1024L * 1024L,
    private val maxDepth: Int = 64,
) {
    init {
        require(maxEntries > 0 && maxFileBytes > 0 && maxTotalBytes > 0 && maxDepth > 0)
    }

    fun materialize(
        source: WineContentSource,
        destination: Path,
        disabledPaths: Collection<String> = emptyList(),
    ): MaterializedWineContent {
        val target = destination.toAbsolutePath().normalize()
        val parent = target.parent ?: throw IOException("Wine content destination has no parent")
        prepareParent(parent)
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Wine content destination already exists")
        }
        val disabled = disabledPaths.map(::normalizeDisabledPath).toSet()
        val staging = parent.resolve(".${target.fileName}.staging-${UUID.randomUUID()}").normalize()
        if (staging.parent != parent) throw IOException("Wine content staging escaped its parent")
        Files.createDirectory(staging)
        val budget = Budget()
        return try {
            copyDirectory(source, relative = "", output = staging, depth = 0, disabled = disabled, budget = budget)
            move(staging, target)
            MaterializedWineContent(
                root = target,
                files = budget.files,
                directories = budget.directories,
                bytes = budget.bytes,
                skippedEntries = budget.skipped,
            )
        } catch (error: Exception) {
            deleteTree(staging, parent)
            throw error
        }
    }

    fun discard(content: MaterializedWineContent) {
        val target = content.root.toAbsolutePath().normalize()
        val parent = target.parent ?: throw IOException("Wine content destination has no parent")
        deleteTree(target, parent)
    }

    private fun copyDirectory(
        source: WineContentSource,
        relative: String,
        output: Path,
        depth: Int,
        disabled: Set<String>,
        budget: Budget,
    ) {
        if (depth > maxDepth) throw IOException("Wine content exceeds the directory depth limit")
        var offset = 0
        do {
            val page = source.list(relative, offset)
            if (page.hasMore && page.entries.isEmpty()) {
                throw IOException("Wine content source returned an empty non-terminal page")
            }
            for (entry in page.entries) {
                validateName(entry.name)
                budget.entries = Math.addExact(budget.entries, 1)
                if (budget.entries > maxEntries) throw IOException("Wine content exceeds the entry limit")
                val childRelative = if (relative.isEmpty()) entry.name else "$relative/${entry.name}"
                val caseKey = childRelative.lowercase(Locale.ROOT)
                if (!budget.casePaths.add(caseKey)) {
                    throw IOException("Wine content contains duplicate or case-colliding paths")
                }
                if (isDisabled(caseKey, disabled)) {
                    budget.skipped++
                    continue
                }
                val child = output.resolve(entry.name).normalize()
                if (child.parent != output.normalize()) throw IOException("Wine content child escaped destination")
                if (entry.directory) {
                    Files.createDirectory(child)
                    budget.directories++
                    copyDirectory(source, childRelative, child, depth + 1, disabled, budget)
                } else {
                    copyFile(source, childRelative, child, entry.declaredBytes, budget)
                }
            }
            offset = Math.addExact(offset, page.entries.size)
        } while (page.hasMore)
    }

    private fun copyFile(
        source: WineContentSource,
        relative: String,
        target: Path,
        declaredBytes: Long?,
        budget: Budget,
    ) {
        if (declaredBytes != null && declaredBytes !in 0..maxFileBytes) {
            throw IOException("Wine content file exceeds the file size limit")
        }
        var fileBytes = 0L
        source.open(relative).use { input ->
            Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    fileBytes = Math.addExact(fileBytes, count.toLong())
                    if (fileBytes > maxFileBytes) throw IOException("Wine content file exceeds the file size limit")
                    val newTotal = Math.addExact(budget.bytes, count.toLong())
                    if (newTotal > maxTotalBytes) throw IOException("Wine content exceeds the total size limit")
                    output.write(buffer, 0, count)
                    budget.bytes = newTotal
                }
            }
        }
        if (declaredBytes != null && fileBytes != declaredBytes) {
            throw IOException("Wine content file size changed during materialization")
        }
        budget.files++
    }

    private fun validateName(name: String) {
        if (
            name.length !in 1..MAX_NAME_LENGTH ||
            name == "." ||
            name == ".." ||
            '/' in name ||
            '\\' in name ||
            '\u0000' in name
        ) {
            throw IOException("Wine content source returned an unsafe name")
        }
    }

    private fun normalizeDisabledPath(path: String): String {
        val normalized = path.replace('\\', '/').trim('/')
        if (normalized.isEmpty() || normalized.length > MAX_DISABLED_PATH_LENGTH) {
            throw IOException("disabled Wine content path is invalid")
        }
        val segments = normalized.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }) {
            throw IOException("disabled Wine content path is invalid")
        }
        return normalized.lowercase(Locale.ROOT)
    }

    private fun isDisabled(relativeCaseKey: String, disabled: Set<String>): Boolean =
        relativeCaseKey in disabled || disabled.any { relativeCaseKey.startsWith("$it/") }

    private fun prepareParent(parent: Path) {
        if (!Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(parent)
        if (Files.isSymbolicLink(parent) || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Wine content parent must be a real directory")
        }
    }

    private fun move(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target)
        }
    }

    private fun deleteTree(target: Path, allowedParent: Path) {
        val normalized = target.toAbsolutePath().normalize()
        if (normalized == allowedParent || !normalized.startsWith(allowedParent)) {
            throw IOException("refusing to clean outside Wine content staging")
        }
        if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private class Budget(
        var entries: Int = 0,
        var files: Int = 0,
        var directories: Int = 0,
        var bytes: Long = 0,
        var skipped: Int = 0,
        val casePaths: MutableSet<String> = mutableSetOf(),
    )

    private companion object {
        const val COPY_BUFFER_BYTES = 64 * 1024
        const val MAX_NAME_LENGTH = 255
        const val MAX_DISABLED_PATH_LENGTH = 4096
    }
}

internal class AndroidWineContentSource(
    private val resolver: ContentResolver,
    private val rootUri: Uri,
) : WineContentSource {
    init {
        require(
            rootUri.scheme == ContentResolver.SCHEME_CONTENT &&
                rootUri.query == null &&
                rootUri.fragment == null,
        )
    }

    override fun list(relativeDirectory: String, offset: Int): WineContentPage {
        require(offset >= 0)
        val directory = uri(relativeDirectory)
        val pageUri = RuntimeGameContentContract.childrenUri(directory, offset)
        val cursor = resolver.query(
            pageUri,
            arrayOf(
                OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE,
                RuntimeGameContentContract.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        ) ?: throw IOException("game content provider did not return directory entries")
        return cursor.use {
            val nameColumn = it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            val sizeColumn = it.getColumnIndexOrThrow(OpenableColumns.SIZE)
            val typeColumn = it.getColumnIndexOrThrow(RuntimeGameContentContract.COLUMN_MIME_TYPE)
            val entries = buildList {
                while (it.moveToNext()) {
                    val type = it.getString(typeColumn)
                    add(
                        WineContentEntry(
                            name = it.getString(nameColumn),
                            declaredBytes = if (it.isNull(sizeColumn)) null else it.getLong(sizeColumn),
                            directory = type == RuntimeGameContentContract.DIRECTORY_MIME_TYPE,
                        ),
                    )
                }
            }
            WineContentPage(
                entries = entries,
                hasMore = it.extras.getBoolean(RuntimeGameContentContract.EXTRA_HAS_MORE, false),
            )
        }
    }

    override fun open(relativeFile: String): InputStream = resolver.openInputStream(uri(relativeFile))
        ?: throw IOException("game content file is unavailable")

    private fun uri(relative: String): Uri {
        val builder = rootUri.buildUpon()
        if (relative.isNotEmpty()) relative.split('/').forEach(builder::appendPath)
        return builder.build()
    }
}
