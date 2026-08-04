package io.github.megajava505.androidport.saves

import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TransactionalSaveStoreTest {
    @Test
    fun `snapshot restores files without touching another build`() {
        val root = createTempDirectory("save-store-")
        try {
            val store = store(root)
            val active = store.activeDirectory(GAME_ID, BUILD_ID)
            active.resolve("slot1.sav").writeText("before")
            active.resolve("nested").createDirectories()
            active.resolve("nested/config.json").writeText("settings")
            val otherBuild = store.activeDirectory(GAME_ID, OTHER_BUILD)
            otherBuild.resolve("slot.sav").writeText("other")

            val snapshot = store.createSnapshot(GAME_ID, BUILD_ID)
            active.resolve("slot1.sav").writeText("after")
            active.resolve("nested/config.json").toFile().delete()
            active.resolve("new.sav").writeText("new")

            store.restoreSnapshot(snapshot)

            assertEquals("before", active.resolve("slot1.sav").readText())
            assertEquals("settings", active.resolve("nested/config.json").readText())
            assertFalse(active.resolve("new.sav").exists())
            assertEquals("other", otherBuild.resolve("slot.sav").readText())
            assertTrue(store.verifySnapshot(snapshot).valid)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `corrupted snapshot cannot replace active saves`() {
        val root = createTempDirectory("save-store-")
        try {
            val store = store(root)
            val active = store.activeDirectory(GAME_ID, BUILD_ID)
            active.resolve("slot.sav").writeText("good")
            val snapshot = store.createSnapshot(GAME_ID, BUILD_ID)
            active.resolve("slot.sav").writeText("current")
            snapshot.directory.resolve("content/slot.sav").writeText("tampered")

            assertFalse(store.verifySnapshot(snapshot).valid)
            assertFailsWith<IOException> { store.restoreSnapshot(snapshot) }
            assertEquals("current", active.resolve("slot.sav").readText())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `failed bounded snapshot leaves no published entry`() {
        val root = createTempDirectory("save-store-")
        try {
            val store = TransactionalSaveStore(
                activeRoot = root.resolve("active"),
                snapshotsRoot = root.resolve("snapshots"),
                limits = SaveSnapshotLimits(maxFiles = 2, maxTotalBytes = 8, maxFileBytes = 8, maxDepth = 4),
            )
            val active = store.activeDirectory(GAME_ID, BUILD_ID)
            active.resolve("too-large.sav").writeBytes(ByteArray(9))

            assertFailsWith<IOException> { store.createSnapshot(GAME_ID, BUILD_ID) }
            assertTrue(store.listSnapshots(GAME_ID, BUILD_ID).isEmpty())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `snapshot deletion is scoped to one exact snapshot`() {
        val root = createTempDirectory("save-store-")
        try {
            val store = store(root)
            val active = store.activeDirectory(GAME_ID, BUILD_ID)
            active.resolve("slot.sav").writeText("one")
            val first = store.createSnapshot(GAME_ID, BUILD_ID)
            active.resolve("slot.sav").writeText("two")
            val second = store.createSnapshot(GAME_ID, BUILD_ID)

            assertTrue(store.deleteSnapshot(GAME_ID, BUILD_ID, first.snapshotId))
            assertFalse(first.directory.exists())
            assertTrue(second.directory.exists())
            assertEquals(listOf(second.snapshotId), store.listSnapshots(GAME_ID, BUILD_ID).map { it.snapshotId })
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun store(root: java.nio.file.Path) = TransactionalSaveStore(
        activeRoot = root.resolve("active"),
        snapshotsRoot = root.resolve("snapshots"),
        clock = { 1234L },
    )

    private companion object {
        const val GAME_ID = "game-1"
        const val BUILD_ID = "a000000000000000000000000000000000000000000000000000000000000000"
        const val OTHER_BUILD = "b000000000000000000000000000000000000000000000000000000000000000"
    }
}
