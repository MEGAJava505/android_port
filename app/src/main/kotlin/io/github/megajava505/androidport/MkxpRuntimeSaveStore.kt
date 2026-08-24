package io.github.megajava505.androidport

import android.content.Context
import io.github.megajava505.androidport.saves.TransactionalSaveStore
import java.io.InputStream
import java.io.OutputStream

internal class MkxpRuntimeSaveStore(context: Context) {
    private val store = TransactionalSaveStore(
        activeRoot = context.filesDir.toPath().resolve("mkxp-saves").resolve("active"),
        snapshotsRoot = context.filesDir.toPath().resolve("mkxp-saves").resolve("snapshots"),
    )

    @Synchronized
    fun export(gameId: String, buildId: String, output: OutputStream): Boolean {
        val snapshot = runCatching { store.createSnapshot(gameId, buildId) }.getOrNull() ?: return false
        if (snapshot.fileCount == 0) {
            store.deleteSnapshot(gameId, buildId, snapshot.snapshotId)
            return false
        }
        return runCatching {
            store.exportSnapshot(snapshot, output)
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun import(gameId: String, buildId: String, input: InputStream): Boolean = runCatching {
        val snapshot = store.importSnapshot(gameId, buildId, input)
        store.restoreSnapshot(snapshot)
        true
    }.getOrDefault(false)
}
