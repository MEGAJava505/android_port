package io.github.megajava505.androidport

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import io.github.megajava505.androidport.runtimeipc.RuntimeGameContentContract
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Locale

/** Read-only, prefix-grantable view of one immutable managed game payload. */
internal class GameContentProvider : ContentProvider() {
    private lateinit var payloadRoot: Path

    override fun onCreate(): Boolean {
        val appContext = context?.applicationContext ?: return false
        payloadRoot = appContext.filesDir.toPath().resolve(PAYLOAD_DIRECTORY).toAbsolutePath().normalize()
        return true
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("game payloads are read-only")
        val target = resolve(uri, requireFile = true)
        return ParcelFileDescriptor.open(target.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String {
        val target = resolve(uri, requireFile = false)
        return mimeType(target)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        require(selection == null && selectionArgs == null && sortOrder == null) {
            "selection and sorting are not supported for immutable game content"
        }
        val listChildren = uri.getQueryParameter(RuntimeGameContentContract.QUERY_LIST_CHILDREN) == "true"
        validateQueryParameters(uri, listChildren)
        val target = resolve(uri, requireFile = false, allowListingQuery = listChildren)
        val columns = supportedColumns(projection)
        return if (listChildren) queryChildren(target, uri, columns) else metadataCursor(target, columns)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("game payloads are read-only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("game payloads are read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("game payloads are read-only")

    private fun resolve(uri: Uri, requireFile: Boolean, allowListingQuery: Boolean = false): Path {
        if (
            uri.scheme != "content" ||
            uri.authority != BuildConfig.APPLICATION_ID + AUTHORITY_SUFFIX ||
            uri.fragment != null ||
            (!allowListingQuery && uri.query != null)
        ) {
            throw FileNotFoundException("unknown game content authority")
        }
        val segments = uri.pathSegments
        if (segments.size < 2 || !GAME_ID.matches(segments[0]) || !VERSION_ID.matches(segments[1])) {
            throw FileNotFoundException("invalid game content URI")
        }
        val payload = payloadRoot.resolve(segments[0]).resolve(segments[1]).normalize()
        if (payload == payloadRoot || !payload.startsWith(payloadRoot) || !Files.isDirectory(payload, LinkOption.NOFOLLOW_LINKS)) {
            throw FileNotFoundException("managed game payload is unavailable")
        }
        val relative = segments.drop(2).joinToString("/")
        val target = if (relative.isEmpty()) {
            payload
        } else {
            when (val normalized = SafeRelativePath.normalize(relative)) {
                is PathResult.Invalid -> throw FileNotFoundException("unsafe game content path")
                is PathResult.Valid -> payload.resolve(normalized.path).normalize()
            }
        }
        if (target != payload && !target.startsWith(payload)) throw FileNotFoundException("unsafe game content path")
        rejectSymbolicLinks(payload, target)
        val exists = if (requireFile) {
            Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
        } else {
            Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(target)
        }
        if (!exists) throw FileNotFoundException("game content path is unavailable")
        return target
    }

    private fun validateQueryParameters(uri: Uri, listChildren: Boolean) {
        if (!listChildren) {
            if (uri.query != null) throw FileNotFoundException("unknown game content query")
            return
        }
        val allowed = setOf(
            RuntimeGameContentContract.QUERY_LIST_CHILDREN,
            RuntimeGameContentContract.QUERY_OFFSET,
            RuntimeGameContentContract.QUERY_LIMIT,
        )
        if (uri.queryParameterNames.any { it !in allowed }) {
            throw FileNotFoundException("unknown game content query parameter")
        }
        if (allowed.any { uri.getQueryParameters(it).size > 1 }) {
            throw FileNotFoundException("duplicate game content query parameter")
        }
        if (uri.getQueryParameter(RuntimeGameContentContract.QUERY_LIST_CHILDREN) != "true") {
            throw FileNotFoundException("invalid child-listing query")
        }
    }

    private fun queryChildren(target: Path, uri: Uri, columns: Array<String>): Cursor {
        if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            throw FileNotFoundException("child listing requires a directory")
        }
        val offset = uri.getQueryParameter(RuntimeGameContentContract.QUERY_OFFSET)
            ?.toIntOrNull() ?: 0
        val limit = uri.getQueryParameter(RuntimeGameContentContract.QUERY_LIMIT)
            ?.toIntOrNull() ?: RuntimeGameContentContract.DEFAULT_PAGE_SIZE
        if (offset < 0 || limit !in 1..RuntimeGameContentContract.MAX_PAGE_SIZE) {
            throw FileNotFoundException("invalid child-listing page")
        }
        val children = mutableListOf<Path>()
        Files.newDirectoryStream(target).use { entries ->
            entries.forEach { child ->
                if (
                    !Files.isSymbolicLink(child) &&
                    (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS) ||
                        Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS))
                ) {
                    if (children.size >= MAX_DIRECTORY_ENTRIES) {
                        throw FileNotFoundException("game content directory is too large to enumerate")
                    }
                    children.add(child)
                }
            }
        }
        children.sortWith(
            compareBy<Path> { it.fileName.toString().lowercase(Locale.ROOT) }
                .thenBy { it.fileName.toString() },
        )
        val page = children.drop(offset).take(limit)
        return MatrixCursor(columns, page.size).apply {
            page.forEach { child -> addMetadataRow(newRow(), child, columns) }
            setExtras(Bundle(1).apply {
                putBoolean(
                    RuntimeGameContentContract.EXTRA_HAS_MORE,
                    offset.toLong() + page.size.toLong() < children.size.toLong(),
                )
            })
        }
    }

    private fun metadataCursor(target: Path, columns: Array<String>): Cursor =
        MatrixCursor(columns, 1).apply { addMetadataRow(newRow(), target, columns) }

    private fun addMetadataRow(row: MatrixCursor.RowBuilder, target: Path, columns: Array<String>) {
        columns.forEach { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> row.add(target.fileName.toString())
                OpenableColumns.SIZE -> row.add(
                    if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) Files.size(target) else null,
                )
                RuntimeGameContentContract.COLUMN_MIME_TYPE -> row.add(mimeType(target))
            }
        }
    }

    private fun supportedColumns(projection: Array<out String>?): Array<String> =
        (projection ?: DEFAULT_PROJECTION).filter(SUPPORTED_COLUMNS::contains).toTypedArray()

    private fun mimeType(target: Path): String {
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            return RuntimeGameContentContract.DIRECTORY_MIME_TYPE
        }
        val extension = target.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    private fun rejectSymbolicLinks(payload: Path, target: Path) {
        var current = payload
        payload.relativize(target).forEach { segment ->
            current = current.resolve(segment)
            if (Files.isSymbolicLink(current)) throw FileNotFoundException("symbolic links are not exposed")
        }
    }

    companion object {
        private const val AUTHORITY_SUFFIX = ".games"
        private const val PAYLOAD_DIRECTORY = "game-payloads"
        private const val MAX_DIRECTORY_ENTRIES = 100_000
        private val GAME_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        private val VERSION_ID = Regex("^[0-9a-f]{64}$")
        private val DEFAULT_PROJECTION = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            RuntimeGameContentContract.COLUMN_MIME_TYPE,
        )
        private val SUPPORTED_COLUMNS = DEFAULT_PROJECTION.toSet()

        fun rootUri(gameId: String, versionId: String): Uri {
            require(GAME_ID.matches(gameId)) { "invalid game ID" }
            require(VERSION_ID.matches(versionId)) { "invalid game version ID" }
            return Uri.Builder()
                .scheme("content")
                .authority(BuildConfig.APPLICATION_ID + AUTHORITY_SUFFIX)
                .appendPath(gameId)
                .appendPath(versionId)
                .build()
        }
    }
}
