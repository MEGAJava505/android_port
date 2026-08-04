package io.github.megajava505.androidport.adapter

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.GameFingerprint
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompatibilityAdapterTest {
    @Test
    fun `registry prefers the most specific matching fingerprint`() {
        val actual = fingerprint(
            "structure.v1" to "a".repeat(64),
            "file:game.exe" to "b".repeat(64),
        )
        val generic = recipe("adapter.generic", fingerprint("structure.v1" to "a".repeat(64)))
        val exact = recipe(
            "adapter.exact",
            fingerprint("structure.v1" to "a".repeat(64), "file:game.exe" to "b".repeat(64)),
        )

        val report = CompatibilityRecipeRegistry.match(actual, listOf(generic, exact))

        assertEquals(listOf("adapter.exact", "adapter.generic"), report.matches.map { it.recipe.adapterId })
        assertTrue(report.rejected.isEmpty())
    }

    @Test
    fun `overlay collects only declarative runtime effects`() {
        val overlay = CompatibilityOverlayBuilder.build(
            recipe("adapter.web-fix", fingerprint("structure.v1" to "a".repeat(64))).copy(
                operations = listOf(
                    AdapterOperation.DisablePlugin("www/js/plugins/DesktopOnly.js"),
                    AdapterOperation.SetRuntimeOption("renderer", "webgl"),
                    AdapterOperation.AddLaunchArgument("--safe-mode"),
                    AdapterOperation.MapSavePath("www/save"),
                ),
                savePaths = listOf("profile/saves"),
                inputProfileId = "rpg-maker.default",
            ),
        )

        assertEquals(setOf("www/js/plugins/DesktopOnly.js"), overlay.disabledPluginPaths)
        assertEquals(mapOf("renderer" to "webgl"), overlay.runtimeOptions)
        assertEquals(listOf("--safe-mode"), overlay.launchArguments)
        assertEquals(listOf("profile/saves", "www/save"), overlay.savePaths)
        assertEquals(64, overlay.recipeDigest.length)
    }

    @Test
    fun `store installs reuses and rolls back one overlay`() {
        val root = createTempDirectory("adapter-store-")
        try {
            val store = TransactionalAdapterStore(root)
            val overlay = CompatibilityOverlayBuilder.build(
                recipe("adapter.web-fix", fingerprint("structure.v1" to "a".repeat(64))),
            )
            val buildId = "a".repeat(64)

            val first = store.install("game-1", buildId, overlay)
            val second = store.install("game-1", buildId, overlay)

            assertFalse(first.reused)
            assertTrue(second.reused)
            assertEquals(overlay, store.load("game-1", buildId, overlay.adapterId))
            assertTrue(store.rollback("game-1", buildId, overlay.adapterId))
            assertFalse(first.directory.exists())
            assertFalse(store.rollback("game-1", buildId, overlay.adapterId))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `same adapter ID cannot silently change its recipe`() {
        val root = createTempDirectory("adapter-store-")
        try {
            val store = TransactionalAdapterStore(root)
            val first = CompatibilityOverlayBuilder.build(
                recipe("adapter.web-fix", fingerprint("structure.v1" to "a".repeat(64))),
            )
            val changed = CompatibilityOverlayBuilder.build(
                recipe("adapter.web-fix", fingerprint("structure.v1" to "a".repeat(64))).copy(
                    operations = listOf(AdapterOperation.AddLaunchArgument("--changed")),
                ),
            )
            val buildId = "a".repeat(64)
            store.install("game-1", buildId, first)

            assertFailsWith<java.io.IOException> { store.install("game-1", buildId, changed) }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun recipe(adapterId: String, fingerprint: GameFingerprint) = CompatibilityRecipe(
        adapterId = adapterId,
        schemaVersion = 1,
        fingerprints = listOf(fingerprint),
        runtimeId = "builtin.web",
    )

    private fun fingerprint(vararg values: Pair<String, String>) =
        GameFingerprint("android-port-sha256-v1", mapOf(*values))
}
