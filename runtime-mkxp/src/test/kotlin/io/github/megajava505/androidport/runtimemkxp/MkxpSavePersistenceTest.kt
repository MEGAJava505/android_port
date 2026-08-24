package io.github.megajava505.androidport.runtimemkxp

import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MkxpSavePersistenceTest {
    @Test
    fun defaultPolicyPersistsGenerationFilesAndSaveDirectoryOnly() = withRoot { root ->
        val game = root.resolve("session/game").createDirectories()
        game.resolve("Save01.rvdata2").writeText("slot")
        game.resolve("Save/custom.dat").apply { parent.createDirectories() }.writeText("custom")
        game.resolve("Data/Map001.rvdata2").apply { parent.createDirectories() }.writeText("asset")
        game.resolve("Save01.rvdata").writeText("wrong-generation")
        val persistence = MkxpSavePersistence(root.resolve("persistent"))
        val spec = MkxpSaveSpec.create(RgssGeneration.RGSS3, emptyList())

        val persisted = persistence.persist(GAME_ID, BUILD_ID, game, spec)
        game.toFile().deleteRecursively()
        game.createDirectories()
        game.resolve("Data/Map001.rvdata2").apply { parent.createDirectories() }.writeText("fresh-asset")
        val restored = persistence.restore(GAME_ID, BUILD_ID, game, spec)

        assertEquals(listOf("Save/custom.dat", "Save01.rvdata2"), persisted.relativeFiles.sorted())
        assertEquals(persisted, restored)
        assertEquals("slot", game.resolve("Save01.rvdata2").readText())
        assertEquals("custom", game.resolve("Save/custom.dat").readText())
        assertEquals("fresh-asset", game.resolve("Data/Map001.rvdata2").readText())
        assertFalse(game.resolve("Save01.rvdata").exists())
    }

    @Test
    fun configuredPathsOverrideDefaultsAndPreserveFilesAndDirectories() = withRoot { root ->
        val game = root.resolve("session/game").createDirectories()
        game.resolve("profile/saves/slot.sav").apply { parent.createDirectories() }.writeText("nested")
        game.resolve("global.dat").writeText("global")
        game.resolve("Save01.rxdata").writeText("not-selected")
        val persistence = MkxpSavePersistence(root.resolve("persistent"))
        val spec = MkxpSaveSpec.create(RgssGeneration.RGSS1, listOf("profile/saves", "global.dat"))

        persistence.persist(GAME_ID, BUILD_ID, game, spec)
        game.toFile().deleteRecursively()
        game.createDirectories()
        persistence.restore(GAME_ID, BUILD_ID, game, spec)

        assertEquals("nested", game.resolve("profile/saves/slot.sav").readText())
        assertEquals("global", game.resolve("global.dat").readText())
        assertFalse(game.resolve("Save01.rxdata").exists())
        assertEquals(
            listOf(MkxpSavePathKind.DIRECTORY, MkxpSavePathKind.FILE),
            spec.reportedPaths(game).map(MkxpReportedSavePath::kind),
        )
    }

    @Test
    fun overlappingConfiguredDirectoriesDoNotDoubleCountFiles() = withRoot { root ->
        val game = root.resolve("session/game").createDirectories()
        game.resolve("profile/saves/slot.sav").apply { parent.createDirectories() }.writeText("slot")
        val persistence = MkxpSavePersistence(root.resolve("persistent"))
        val spec = MkxpSaveSpec.create(RgssGeneration.RGSS3, listOf("profile", "profile/saves"))

        val persisted = persistence.persist(GAME_ID, BUILD_ID, game, spec)

        assertEquals(1, persisted.fileCount)
        assertEquals(4, persisted.totalBytes)
    }

    @Test
    fun republishingAnEmptySelectionRemovesDeletedSaves() = withRoot { root ->
        val game = root.resolve("session/game").createDirectories()
        val persistence = MkxpSavePersistence(root.resolve("persistent"))
        val spec = MkxpSaveSpec.create(RgssGeneration.RGSS2, emptyList())
        game.resolve("Save1.rvdata").writeText("old")
        persistence.persist(GAME_ID, BUILD_ID, game, spec)

        Files.delete(game.resolve("Save1.rvdata"))
        persistence.persist(GAME_ID, BUILD_ID, game, spec)
        game.toFile().deleteRecursively()
        game.createDirectories()

        assertEquals(0, persistence.restore(GAME_ID, BUILD_ID, game, spec).fileCount)
        assertFalse(game.resolve("Save1.rvdata").exists())
    }

    @Test
    fun failedBoundedPublishKeepsThePreviousNamespace() = withRoot { root ->
        val game = root.resolve("session/game").createDirectories()
        val persistence = MkxpSavePersistence(
            root.resolve("persistent"),
            MkxpSaveLimits(maxFiles = 2, maxDirectories = 2, maxTotalBytes = 8, maxFileBytes = 8, maxDepth = 4),
        )
        val spec = MkxpSaveSpec.create(RgssGeneration.RGSS3, emptyList())
        game.resolve("Save01.rvdata2").writeText("good")
        persistence.persist(GAME_ID, BUILD_ID, game, spec)

        game.resolve("Save01.rvdata2").writeBytes(ByteArray(9))
        org.junit.Assert.assertThrows(IOException::class.java) {
            persistence.persist(GAME_ID, BUILD_ID, game, spec)
        }
        game.toFile().deleteRecursively()
        game.createDirectories()
        persistence.restore(GAME_ID, BUILD_ID, game, spec)

        assertEquals("good", game.resolve("Save01.rvdata2").readText())
        assertTrue(root.resolve("persistent/$GAME_ID/$BUILD_ID").exists())
    }

    @Test
    fun storageIsIsolatedByBuildFingerprint() = withRoot { root ->
        val game = root.resolve("session/game").createDirectories()
        val persistence = MkxpSavePersistence(root.resolve("persistent"))
        val spec = MkxpSaveSpec.create(RgssGeneration.RGSS1, emptyList())
        game.resolve("Save1.rxdata").writeText("build-a")
        persistence.persist(GAME_ID, BUILD_ID, game, spec)
        game.resolve("Save1.rxdata").writeText("build-b")
        persistence.persist(GAME_ID, OTHER_BUILD_ID, game, spec)

        game.toFile().deleteRecursively()
        game.createDirectories()
        persistence.restore(GAME_ID, BUILD_ID, game, spec)
        assertEquals("build-a", game.resolve("Save1.rxdata").readText())
        persistence.restore(GAME_ID, OTHER_BUILD_ID, game, spec)
        assertEquals("build-b", game.resolve("Save1.rxdata").readText())
    }

    private fun withRoot(block: (java.nio.file.Path) -> Unit) {
        val root = createTempDirectory("mkxp-save-")
        try {
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val GAME_ID = "game-1"
        const val BUILD_ID = "a000000000000000000000000000000000000000000000000000000000000000"
        const val OTHER_BUILD_ID = "b000000000000000000000000000000000000000000000000000000000000000"
    }
}
