package io.github.megajava505.androidport.runtimeipc

import android.net.Uri
import android.provider.DocumentsContract

/** Public read-only content contract shared by the launcher and runtime APKs. */
object RuntimeGameContentContract {
    const val QUERY_LIST_CHILDREN = "listChildren"
    const val QUERY_OFFSET = "offset"
    const val QUERY_LIMIT = "limit"
    const val EXTRA_HAS_MORE = "io.github.megajava505.androidport.runtimeipc.HAS_MORE"
    const val COLUMN_MIME_TYPE = DocumentsContract.Document.COLUMN_MIME_TYPE
    const val DIRECTORY_MIME_TYPE = DocumentsContract.Document.MIME_TYPE_DIR
    const val DEFAULT_PAGE_SIZE = 256
    const val MAX_PAGE_SIZE = 512

    fun childrenUri(
        directoryUri: Uri,
        offset: Int = 0,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): Uri {
        require(offset >= 0) { "offset must be non-negative" }
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        return directoryUri.buildUpon()
            .clearQuery()
            .fragment(null)
            .appendQueryParameter(QUERY_LIST_CHILDREN, "true")
            .appendQueryParameter(QUERY_OFFSET, offset.toString())
            .appendQueryParameter(QUERY_LIMIT, limit.toString())
            .build()
    }
}
